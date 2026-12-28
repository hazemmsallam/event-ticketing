# Booking and payment code map

Use this guide when changing how a customer reserves, edits or pays for mixed inventory. The public HTTP API, database schema and Spring transaction boundaries stay unchanged.

## Entry points

| Use case | Entry point | Where to change the rule |
| --- | --- | --- |
| Hold or replace a selection | [BookingController](../src/main/java/com/eventticketing/web/mobile/BookingController.java) → [ReservationService](../src/main/java/com/eventticketing/reservation/service/ReservationService.java) | [HoldCommands](../src/main/java/com/eventticketing/reservation/service/HoldCommands.java) coordinates the all-or-nothing change, cancellation and lazy expiry. |
| Allocate seats or reserve a table | [HoldInventory](../src/main/java/com/eventticketing/reservation/service/HoldInventory.java) | Selection limits, per-section GA checks, table ownership and eligibility. [TablePlan](../src/main/java/com/eventticketing/catalog/service/TablePlan.java) resolves the event offer. [SeatOrder](../src/main/java/com/eventticketing/reservation/service/SeatOrder.java) and [SeatAllocator](../src/main/java/com/eventticketing/reservation/service/SeatAllocator.java) handle physical adjacency. |
| Compute the held amount | [BookingPricing](../src/main/java/com/eventticketing/reservation/service/BookingPricing.java) | Snapshot new seat and GA lines and calculate totals from held lines. A whole table contributes its price once and its full guest count. |
| Pay | [PaymentService](../src/main/java/com/eventticketing/reservation/service/PaymentService.java) | Coordinates [PaymentOperations](../src/main/java/com/eventticketing/reservation/service/PaymentOperations.java) and [PaymentGateway](../src/main/java/com/eventticketing/payment/PaymentGateway.java). The orchestrator uses only the transactional steps it needs. |
| Settle a payment | [PaymentTransactions](../src/main/java/com/eventticketing/reservation/service/PaymentTransactions.java) | Validates and starts payment, records the charge reference and atomically confirms an eligible booking. |
| Check stock and issue tickets | [TicketStock](../src/main/java/com/eventticketing/reservation/service/TicketStock.java) → [TicketIssuer](../src/main/java/com/eventticketing/reservation/service/TicketIssuer.java) | Group passes consume the table barcode. Individual chairs require their own barcode when imported inventory is enabled. GA tickets are generated locally. |
| Handle an uncertain result or a refund | [PaymentRecovery](../src/main/java/com/eventticketing/reservation/service/PaymentRecovery.java) | Explicit reconciliation decisions, refund claims, failed recovery attempts and operator review. |

## Transaction rules

1. The Spring-managed `ReservationService` is the transaction boundary. Its internal collaborators run in the caller's transaction. Call the facade through Spring when a new transaction is required.
2. Under `READ_COMMITTED`, creation locks the event then the customer. [BookingLocks](../src/main/java/com/eventticketing/reservation/service/BookingLocks.java) keeps the event-before-booking order for edits, cancellation and payments. Release expired inventory and flush those updates before inserting replacement holds.
3. Editing keeps the original deadline. Stock checks run before changing a booking. GA checks credit the current hold. Owner reads may expire a booking and release inventory. Keep those reads writable.
4. A permanent event cancellation already holds the event lock. Releasing its pending bookings requires the same transaction (`MANDATORY`).
5. Record a recovery failure via the facade in an independent transaction (`REQUIRES_NEW`) so a failed settlement rollback cannot erase the failure counter.

## Payment sequence

```text
PaymentService.pay
  beginPayment                 transaction 1, store INITIATED and the attempt key
  gateway.charge               outside the database transaction
  recordChargeIssued           transaction 2, successful charge reference
  applyPaymentResult           transaction 3, confirm booking and issue tickets
    if the hold became unavailable after a successful charge
      reconcile                claim REFUND_PENDING under the event lock
      gateway.refund           outside the database transaction
      markRefunded             commit REFUNDED after acknowledgment
```

An uncertain charge keeps its original attempt key. A terminal decline allows a new attempt using the latest total. The [demo gateway](../src/main/java/com/eventticketing/payment/FakePaymentGateway.java) keeps the original reference even after refund so replay cannot produce another charge. Its in-memory ledger is lost on restart.

There is **no automatic reconciliation worker**. An operator requeue changes state and clears retry metadata. Resolving an uncertain result still requires an explicit recovery call with a verified provider outcome. The current recovery code treats an empty lookup as a failed payment. An unavailable provider or lost demo ledger cannot prove a charge failed. Resolve that distinction before connecting a real provider. The existing repository cutoff also delays retries for at least one hour after a recorded failure.

## Regression checks

Run the focused tests from the backend root using Java 25 and Maven.

```shell
mvn "-Dtest=FakePaymentGatewayTest,PaymentServiceTest,MixedBookingServiceTest,TicketInventoryServiceTest,SeatAllocatorTest" test
```

- [FakePaymentGatewayTest](../src/test/java/com/eventticketing/payment/FakePaymentGatewayTest.java) checks idempotent charge replay after refund and isolation between keys.
- [PaymentServiceTest](../src/test/java/com/eventticketing/reservation/service/PaymentServiceTest.java) covers timeouts, manual review and requeue, retries after decline, successful settlement and refunds.
- [MixedBookingServiceTest](../src/test/java/com/eventticketing/reservation/MixedBookingServiceTest.java) covers mixed inventory, atomic edits, expiration, service fees and exact ticket issuance.
- For the MySQL transaction and concurrency checks, run [BookingFlowIntegrationTest](../src/test/java/com/eventticketing/reservation/BookingFlowIntegrationTest.java) and [ConcurrentBookingIntegrationTest](../src/test/java/com/eventticketing/reservation/ConcurrentBookingIntegrationTest.java) against the isolated test database.
