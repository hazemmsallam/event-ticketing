# Old vs new • مقارنة النسختين

النتيجة **887 من 887** قبل التعديل و**922 من 922** بعده. الفرق 35 اختبار. أُعيد تشغيل النسخة الأصلية من كل مشروع بعزلها عن النسخة المعدلة، وفحصنا توافق النتائج بالإضافة لنجاح كل مجموعة. اختبار المقارنة على النسخة القديمة تشغيل إضافي خارج عددها الأصلي.

| Suite | Baseline | Refactor | Added |
|---|---:|---:|---:|
| Spring Boot / MySQL | 293 | 306 | 13 |
| Server viewer / Node | 126 | 129 | 3 |
| Admin / Spring MVC | 57 | 63 | 6 |
| Admin / browser JS | 254 | 260 | 6 |
| Flutter | 157 | 164 | 7 |
| **Total** | **887** | **922** | **35** |

## What actually changed

- لما أغلقنا مقعد واحد من أصل ثلاثة، الخريطة عرضت مقعدين ورفضت حجز الثالث بالنسختين. ملخّص أسعار الفعالية القديمة وحده عرض ثلاثة. بعد الإصلاح صار يعرض اثنين. بعد إعادة الفتح، تطابقت الأرقام.
- عند تأكيد تغيير طاولة، حافظ الأدمن الجديد على رمز الخطأ وحالة 422 بدل تحويل كل الأخطاء إلى 400. الطلب الثاني يحتاج موافقة المشرف. التعارض عند إغلاق كرسي يرجع للخريطة مع تنبيه.
- في Flutter أصلحنا إغلاق شاشة «تذاكري» بعد الدفع وتحديث القوائم داخل `setState`. اختبرنا المسارين من الخريطة ومن سجل الحجوزات. أضفنا حماية لاختبار تكرار محاولة الخصم الوهمي بعد الاسترداد.
- هاي النتائج تغطي الحالات المجرّبة. ما جرّبنا موبايل فعلي ولا بوابة دفع حقيقية أو نشر على Cloudflare. النسخ العاملة ومفاتيح التوقيع وقاعدة التطوير بقيت خارج التجربة.

## Revisions and method

| Local repository | Original commit | Refactored source |
|---|---|---|
| event-ticketing | `853d481` | `refactor/solid` in this checkout |
| admin | `36aff1d` | `2de76cf` |
| ticketing_mobile | `a729978` | `54fae18` including `c010f67` |

Use `git diff <original> HEAD` inside each copy. The shallow history contains the starting point and new commits. Each copy has its own Git metadata. There is no configured remote.

- Backend built an executable Spring Boot JAR under Java 25. All 293 original Java test names and 126 original Node cases were present in the new run. Existing tests that referred to renamed Java types were updated. Every MySQL integration test used an isolated instance and a fresh schema per class. The 306 count includes the new comparison test.
- Admin retained the 67 Spring route mappings and 37 literal outgoing paths checked. The old and new calculations matched for 576 geometry combinations. The empty and 567-seat editor examples produced identical payloads in an offline browser check. Client contract tests mock the upstream API. See [admin handover](../../admin/docs/SOLID.md).
- Flutter retained all 157 original test cases. Static analysis reported no issues and the Android debug Kotlin target compiled. Widget tests with fake clients cover checkout and navigation. See [mobile handover](../../ticketing_mobile/docs/SOLID.md).

## Booking comparison

[BookingContractComparisonTest](../src/test/java/com/eventticketing/reservation/BookingContractComparisonTest.java) ran unchanged against both code versions. It calls Spring services and controller methods with real test MySQL and simulated payment. It compares serializable responses without HTTP framing. Seat IDs are pinned on synthetic rows before event creation to keep insert order from changing the comparison. The test removes variable timestamps and payment references, preserves reference presence, and checks the hold deadline across an edit. Each pricing-only response must equal the full map with its geometry removed.

| Step | Observed on both runs unless stated |
|---|---|
| `available`, `oneBlocked`, `reopened` | Three seats initially. After closing one, booking that seat is rejected. Only `oneBlocked.eventPricing[0].available` differs, 3 before and 2 after. |
| `threeHeld`, `held`, `threePaid`, `soldOut` | Three seats, 93 JOD including 3 JOD in fees, three confirmed tickets and no seats left. |
| `mixedHeld`, `mixedInitial`, `mixedEdited`, `mixedChanged` | One seat and two GA admissions changed to the other seat and three GA admissions. Original expiry retained. |
| `mixedPaid`, `mixedFinal` | 64 JOD including 4 JOD in fees, four tickets including three GA admissions. |

The [comparison script](compare-bookings.cjs) checks all 13 snapshots and accepts exactly the count correction. The separate mixed inventory, concurrent booking and admin tests cover cases beyond these two scenarios. The comparator does not assess timing, visual quality or the entire system over a real network.

## Reproduce the checks

Start in the refactored backend repository. Use Java 25, Maven, recent Node.js and either Docker with MySQL support or a dedicated test MySQL 8 instance. [TestDatabase](../src/test/java/com/eventticketing/support/TestDatabase.java) uses `TICKETING_TEST_MYSQL_PORT` and `TICKETING_TEST_MYSQL_PASSWORD` for an isolated `ticketing_tests` account on loopback. It creates and drops separate `ticketing_it_*` schemas. Without a test database integration tests may be skipped. Check the skipped count before accepting a run.

```powershell
mvn package
$tests = (Get-ChildItem src/test/js/*.test.js).FullName
node --test $tests viewer/mobile-profiles.test.cjs
```

The delivered sibling folder `verification` has the two synthetic responses, so you can repeat the comparison immediately.

```powershell
node docs/compare-bookings.cjs ../verification/before.json ../verification/after.json
```

For a fresh run against the original backend, export the old commit to a new temporary directory. This leaves the source checkout intact. PowerShell example with test MySQL or Docker already configured.

```powershell
$old = Join-Path ([IO.Path]::GetTempPath()) ([guid]::NewGuid().ToString('N'))
New-Item -ItemType Directory -Path $old | Out-Null
git archive 853d481 --format=tar -o "$old/source.tar"
tar -xf "$old/source.tar" -C $old
$case = 'src/test/java/com/eventticketing/reservation/BookingContractComparisonTest.java'
Copy-Item -LiteralPath $case -Destination "$old/$case"
Push-Location $old
try {
    mvn "-Dtest=BookingContractComparisonTest" test
    if ($LASTEXITCODE -ne 0) { throw "Baseline failed" }
} finally { Pop-Location }
mvn "-Dtest=BookingContractComparisonTest" test
if ($LASTEXITCODE -ne 0) { throw "Refactor failed" }
node docs/compare-bookings.cjs "$old/target/contract-comparison.json" target/contract-comparison.json
```

Run the admin and mobile commands in their own documentation with the corresponding toolchains. For a deployment review, separately test a signed release with the actual mobile gateway, a physical device, media playback, reconnection and a full browser-to-server session. The comparison here leaves those systems alone.
