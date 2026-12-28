# Ticketing • دليل الباك إند | Backend handover

**نسخة محلية مستقلة** على فرع `refactor/solid`. نقطة البداية `853d481`. راجع [نتائج المقارنة](VERIFICATION.md) و[دليل الحجز والدفع](BOOKING-SOLID.md) و[تعليمات الإصدار والتوقيع](../viewer/SIGNING.md).

## كيف تتبّع طلب من أول الشاشة لآخر تذكرة؟

1. **القاعة والتصميم.** القاعة الفعلية `Venue` وجدولها `hall`. التصميم `HallLayout` وجدوله `hall_layout`. لما تقرأ `event.getLayout()` بتعرف أي تصميم مربوط بالفعالية، ومنه `venue()` بيعطيك القاعة. اسم `Hall` القديم كان يدل على التصميم. التغيير بأسماء Java والاستعلامات. حافظنا على حقول الـJSON القديمة وأرقام التصاميم والجداول.
2. **تعديل المخطّط.** الأدمن يبعث المخطط إلى `HallService.updateSeats`. ينسّق `LayoutEditor` فحص المساحة والمقاعد والأقسام والطاولات والمخزون المستخدم. لكل سكشن سطح واحد، والسطح يستوعب عدة سكشنز. وقت التعديل، لا تعتبر اسم الطاولة أو رقم الكرسي بديلًا عن المعرّف المخزّن. عند تغيير طاولة غير محجوزة مستخدمة بفعالية، ممكن يلزم تأكيد صريح. تأكيد الأدمن ما بيلغي قيود الحجز.
3. **الفعالية والأسعار.** السكشن جزء من التصميم. السعر لكل فعالية وسكشن. `EventPricingPolicy` بفحص التسعير واكتمال الأقسام القابلة للبيع عند النشر. `SeatBlockService` بيتعامل مع إغلاق مقاعد للفعالية وإعادة فتحها. عدد الكراسي المتاحة بملخص أسعار الفعالية صار يطرح المقاعد المغلقة.
4. **الموبايل.** `GET /api/events/{id}/seats?seats=false` للأسعار وبيانات اختيار العارض. الطلب العادي لنفس المسار بيرجع الخريطة الكاملة. كود العرض الموقّع إله مسار مستقل. الحزمة الواحدة تشمل ملفات الرسم، وطلبات الداتا وتحديث الإتاحة بتظل منفصلة. اختيار كرسي من الخريطة على الهاتف ما بيحجزه تلقائيًا.
5. **الحجز.** `ReservationService` بيفتح المعاملة. `HoldCommands` بنفّذ الحجز والتعديل والإلغاء، و`HoldInventory` بفحص المخزون، و`BookingPricing` بيحسب المبلغ. التعديل بيحافظ على الموعد النهائي الأصلي. قفل الفعالية قبل قفل العميل أو الحجز مهم لمنع تضارب الطلبات.
6. **الدفع.** `PaymentService` بنادي بوابة الدفع خارج معاملة قاعدة البيانات. بعد نجاح الخصم، بحفظ المرجع قبل تأكيد الحجز وإصدار التذاكر. بوابة الدفع وهمية وسجلّها بالذاكرة. ما في عامل خلفي تلقائي يحسم نتائج الدفع المعلّقة. خطوات الاسترداد والتدخّل موضّحة بدليل الحجز.

## Object model and public boundaries

This is still a single Spring Boot application on Java 25. No Flyway migration, DDL, production data conversion or service split is required. The diagram shows ownership and association direction. A booking can contain multiple kinds of inventory.

```text
Venue (hall)
  └─ HallLayout (hall_layout) ← Event → EventPricing → Section
       ├─ LayoutSurface ← Section ← Seat
       │                 └─ VenueTable ← optional seat members
       └─ LayoutObject (decoration) and stage outline on the layout
Event → Booking → seat lines / table lines / GA quantities
                → payment attempts → issued tickets on confirmation
```

[Venue](../src/main/java/com/eventticketing/catalog/domain/Venue.java) and [HallLayout](../src/main/java/com/eventticketing/catalog/domain/HallLayout.java) retain the original database identities. [Event](../src/main/java/com/eventticketing/catalog/domain/Event.java) references the latter. `HallRepository` is now [HallLayoutRepository](../src/main/java/com/eventticketing/catalog/repository/HallLayoutRepository.java). Update Java imports, derived queries and JPQL when rebasing an old branch. External DTO vocabulary such as `hall` and the existing layout ID conventions are preserved. A Java library user must recompile. No claim of binary compatibility is made.

## Where to change behavior

| Responsibility | Start here | Invariant or extension point |
|---|---|---|
| Venue lifecycle and layout selection | [HallService](../src/main/java/com/eventticketing/catalog/service/HallService.java), [HallLayoutCloner](../src/main/java/com/eventticketing/catalog/service/HallLayoutCloner.java), [VenueLocation](../src/main/java/com/eventticketing/catalog/service/VenueLocation.java) | Creation, cloning, defaults and deletion stay behind the existing transaction facade. An omitted Maps link preserves the pin. An empty link clears it. |
| Templates and editor metadata | [ArchitecturePolicy](../src/main/java/com/eventticketing/catalog/service/ArchitecturePolicy.java), [LayoutRules](../src/main/java/com/eventticketing/catalog/service/LayoutRules.java), [LayoutElementEditor](../src/main/java/com/eventticketing/catalog/service/LayoutElementEditor.java) | Validate active template, hall type and renderer under the template lock. Keep geometry normalization and non-seat elements separate from sales data. |
| Save an edited layout | [LayoutEditor](../src/main/java/com/eventticketing/catalog/service/LayoutEditor.java), [LayoutUsageGuard](../src/main/java/com/eventticketing/catalog/service/LayoutUsageGuard.java), [TableEditGuard](../src/main/java/com/eventticketing/catalog/service/TableEditGuard.java) | Acquire affected event locks when needed before the layout. Check linked inventory before releasing dependents. A late switch to tables can require reloading the layout. |
| Seat labels and assignments | [SeatEditor](../src/main/java/com/eventticketing/catalog/service/SeatEditor.java), [SectionEditor](../src/main/java/com/eventticketing/catalog/service/SectionEditor.java), [HallStands](../src/main/java/com/eventticketing/catalog/service/HallStands.java), [HallTables](../src/main/java/com/eventticketing/catalog/service/HallTables.java) | Prepare the seat diff first. Inspect removed sections before adding incomplete entities. Release dependent keys and flush deleted tables before replacement. Apply changes and resolve section keys. Imported or booked seats cannot move between sections. |
| Event publication | [EventService](../src/main/java/com/eventticketing/catalog/service/EventService.java), [EventPricingPolicy](../src/main/java/com/eventticketing/catalog/service/EventPricingPolicy.java), [EventSales](../src/main/java/com/eventticketing/catalog/service/EventSales.java), [EventSalesAdapter](../src/main/java/com/eventticketing/reservation/service/EventSalesAdapter.java) | The catalog asks for orders, linked tickets, limits, cutoff, cancellation and snapshots through a small interface. The adapter reads reservation state. `TableAvailability` remains a shared DTO dependency. |
| Inventory referenced by the editor | [LayoutSales](../src/main/java/com/eventticketing/catalog/service/LayoutSales.java), [LayoutSalesAdapter](../src/main/java/com/eventticketing/reservation/service/LayoutSalesAdapter.java) | Query assigned seats, booked seats and sections, occupancy, limits and table use within the caller's lock scope. |
| Admin actions | [SeatBlockController](../src/main/java/com/eventticketing/web/admin/SeatBlockController.java) → [SeatBlockService](../src/main/java/com/eventticketing/reservation/service/SeatBlockService.java), [StadiumMediaController](../src/main/java/com/eventticketing/web/admin/StadiumMediaController.java) → [StadiumMediaService](../src/main/java/com/eventticketing/catalog/service/StadiumMediaService.java) | Keep HTTP parsing and authorization at the boundary. Change eligibility, layout media and persistence in the services. |
| Availability and counts | [EventBrowseController](../src/main/java/com/eventticketing/web/mobile/EventBrowseController.java), [AvailabilityQueries](../src/main/java/com/eventticketing/reservation/service/AvailabilityQueries.java), [SeatIdentity](../src/main/java/com/eventticketing/catalog/repository/SeatIdentity.java), [SeatRepository](../src/main/java/com/eventticketing/catalog/repository/SeatRepository.java) | `FULL`, `OCCUPANCY` and `PRICES` share classification. Pricing uses a lightweight seat projection and price lookup, omits seat and drawing arrays and retains `viewerBundle`. Tables can still require chair data. No latency target has been measured. |
| Holds and settlement | [ReservationService](../src/main/java/com/eventticketing/reservation/service/ReservationService.java), [PaymentOperations](../src/main/java/com/eventticketing/reservation/service/PaymentOperations.java), [PaymentService](../src/main/java/com/eventticketing/reservation/service/PaymentService.java) | Keep transaction annotations on the Spring facade. The payment orchestrator depends on the narrower contract. See [lock order and compensation](BOOKING-SOLID.md). |
| Error propagation | [BusinessRuleException](../src/main/java/com/eventticketing/common/exception/BusinessRuleException.java), [ApiError](../src/main/java/com/eventticketing/common/exception/ApiError.java), [GlobalExceptionHandler](../src/main/java/com/eventticketing/common/exception/GlobalExceptionHandler.java) | `code` is optional. Only the table-confirmation rule emits `TABLE_CHANGE_CONFIRMATION_REQUIRED`. The matching admin forwards 422 and `X-Ticketing-Error-Code`. A confirmed retry must still pass the guards. |
| Architecture regression checks | [ServiceBoundaryTest](../src/test/java/com/eventticketing/architecture/ServiceBoundaryTest.java), [ApiErrorContractTest](../src/test/java/com/eventticketing/common/exception/ApiErrorContractTest.java), [ConcurrentBookingIntegrationTest](../src/test/java/com/eventticketing/reservation/ConcurrentBookingIntegrationTest.java) | Protect persistence mappings, facade dependencies, propagation, optional error codes and concurrent operations. |

## Layout save sequence

[LayoutEditor.updateSeats](../src/main/java/com/eventticketing/catalog/service/LayoutEditor.java) runs inside the existing HallService transaction. The cleanup keeps the HTTP contract, schema and lock order unchanged. A missing optional collection and an explicitly empty collection still have different meanings.

1. `lockAndSnapshot` locks affected events when required before locking the layout. It captures assigned seats, admission reductions, existing tables and their usage before any managed entity is mutated. The private LockedLayout record carries those values through the save.
2. `guardInventory` validates section changes and prevents accidental inventory removal. Draft conversions still go through protection checks for imported and booked chairs. `configureCanvas` applies the submitted canvas settings.
3. `SeatEditor.prepare` calculates the diff. Release dependencies of removed sections before applying new seats. `removeOmittedTables` handles dependent links and flush ordering for deleted tables.
4. `SeatEditor.apply` applies seat changes. `applySectionsAndObjects` resolves sections, checks surface membership, reconciles objects and attaches table chairs.
5. `validateAndRecomputeCapacity` checks boundaries, prices, tables, assignment positions and capacity, then runs the live table guard. `reconcileFloorAndFlush` flushes dependent foreign keys before pruning a saved implicit floor and flushes again before mapping the response. These flushes stay inside the original transaction.

The four new [HallServiceTest](../src/test/java/com/eventticketing/catalog/service/HallServiceTest.java) cases ran against both implementations. The complete post-cleanup Java 25 suite passed 310 tests with no skips. The 13 normalized booking snapshots matched the SOLID baseline byte for byte. Use the baseline from `c01a7b9` for this comparison.

### Deleting saved surfaces

Deleting the last seated surface used to send the same empty seat list as a broken editor. The optional `confirmedRemovedSurfaceKeys` field in [UpdateHallSeatsRequest](../src/main/java/com/eventticketing/catalog/dto/UpdateHallSeatsRequest.java) distinguishes an intentional removal on `PUT /api/halls/{id}/seats`. A client removing the saved surface `hall-rear` sends `"confirmedRemovedSurfaceKeys": ["hall-rear"]` alongside the full desired stands, sections, seats and objects. Omit the field for normal saves. It is never stored. No schema migration is needed.

1. After locking, [LayoutUsageGuard](../src/main/java/com/eventticketing/catalog/service/LayoutUsageGuard.java) compares the keys against the saved stands missing from the request. Unknown, duplicate, still-present or missing keys cause a 409. Incomplete or inconsistent content causes a 422. The implicit floor is excluded. Old clients keep the existing empty-save safeguards and conversion rules.
2. When seats become empty, every previous chair must belong to a confirmed surface and every section on a surviving surface must retain its ID. A removed surface cannot donate its seat or section IDs to a replacement. The regular checks for bookings, admission sales, imported tickets and table use still run.
3. After releasing dependent seats, prices and tables, [SectionEditor.removeSurfaceSections](../src/main/java/com/eventticketing/catalog/service/SectionEditor.java) flushes removed sections before their parent surfaces. The existing transaction covers every flush. A published or sold-out event must retain positive capacity and prices for its remaining sellable sections, including any on the floor. Failure rolls back the changes.

[HallServiceTest](../src/test/java/com/eventticketing/catalog/service/HallServiceTest.java) covers confirmations, protected seats and surviving sections. [ConcurrentBookingIntegrationTest](../src/test/java/com/eventticketing/reservation/ConcurrentBookingIntegrationTest.java) exercises MySQL constraints, reloading an empty layout, rollback of event prices and the subsequent booking of the original chair.

## Venue calendar

All layouts of a physical hall share its calendar. [EventService](../src/main/java/com/eventticketing/catalog/service/EventService.java) creates drafts without reserving a time. [VenueSchedule](../src/main/java/com/eventticketing/catalog/service/VenueSchedule.java) runs when an event enters the published or sold-out state from a draft and when a live event changes its times. Canceled events and drafts do not block another show. Intervals include the start and exclude the end, so consecutive shows may meet at exactly the same instant. Existing schedules are left untouched when editing unrelated details.

The transaction locks the event first. Before authorizing the time, `HallLayoutRepository.lockVenueSchedule` locks the physical venue row. `EventRepository.conflictingEvent` uses a read-committed query across every layout of that venue, excluding the event being edited. This lets a waiting publisher see a competing commit without locking another publisher's event row. Keep the public update and status operations at `READ_COMMITTED`. A conflict returns HTTP 409 with the other event ID before any hold cutoff changes. Direct database writes bypass this application policy.

Tests in [ConcurrentBookingIntegrationTest](../src/test/java/com/eventticketing/reservation/ConcurrentBookingIntegrationTest.java) cover concurrent publishing, cloned layouts, matching times at different venues, adjacent intervals, rejected rescheduling, cancellation and returning an event to draft.

## Custom hall rendering

- [studio-link.js](../viewer/v1/studio-link.js) infers open decks from their saved polygon and the room outline. Keep the 24 pixels per metre scale and docking offsets aligned with the builder. The transient builder flag is absent in older saved layouts. [venue-core.js](../viewer/v1/venue-core.js) places the artwork flat on a free deck, keeps the upright backdrop at a wall and leaves separately placed screens alone.
- [stage-guide.js](../viewer/v1/stage-guide.js) clips viewer directions against the room outline. Inside mode chooses an in-room starting position, checks for protruding walls in front of a free stage and targets the deck. The fallback also handles a room without a stage. [custom-hall-v1.js](../viewer/v1/plugins/custom-hall-v1.js) can draw an empty room from scene data even without sections.
- Run `node --test src/test/js/*.test.js viewer/mobile-profiles.test.cjs` and inspect an actual WebGL render for open and wall stages, a concave room and an empty room. Regenerate the tracked mobile bundles before signing. Local source previews and the independently signed mobile release are separate steps.

## Viewer delivery and signing

- [ViewerBundle](../src/main/java/com/eventticketing/catalog/dto/ViewerBundle.java) and [the Node profile reader](../viewer/mobile-profiles.cjs) consume [profiles-v1.json](../src/main/resources/venue-viewer/profiles-v1.json). Both [the packer](../viewer/pack-mobile.cjs) and the server need the registry. The independent [signer](../viewer/sign-mobile.cjs) restricts which assets are eligible.
- `plan` is 2D only. The eight 3D profiles are `standard`, `custom`, `auditorium`, `ballroom`, `roman`, `stadium`, `custom-stadium` and `custom-hall`. Switchable events choose the venue profile even when starting in 2D. Unsupported renderer/version combinations return no profile for the compatibility path.
- The map session can request `GET /viewer/v1/bundles/{profile}.bin`. Flutter checks origin, response size and type, then verifies the manifest with its trusted public key, expiry, release floor and file lengths and digests before publishing code to the WebView. The signature covers static viewer assets. Event JSON, posters, advertising and video remain separate.
- Keep keys and generated distributions outside Git. A local checkout does not contain a newly signed release. For an actual release, review [the signing runbook](../viewer/SIGNING.md), compare the packer and client limits, then publish a matching release atomically. Signing does not replace input escaping, WebView restrictions or CSP.

## Review and rollback

Use `git diff 853d481 HEAD` in this local repository. [HallService](../src/main/java/com/eventticketing/catalog/service/HallService.java) went from 1,305 lines to 390 and [ReservationService](../src/main/java/com/eventticketing/reservation/service/ReservationService.java) from 1,380 to 195. The intent is separate ownership of rules. The application still uses collaborators in the same process, with transaction-scoped work kept together. A change in length alone is no performance or correctness claim.

For rollback in an isolated environment, use the baseline commits listed in [verification](VERIFICATION.md) and restore the corresponding browser assets and mobile build together. Refresh open editors. This refactor adds no schema rollback. Do not lower a device's trusted release floor when rolling back viewer code. Use a newly signed higher release for an approved rollback of static assets.
