# Signed mobile viewer releases

The Android app reads a signed manifest from the map bundle or the individual-file compatibility path and checks the SHA-256 digest and length of each requested static asset before handing it to WebView. The app trusts the Ed25519 public keys compiled into Flutter. Event data, API responses, advertisements and video are outside this signature. Older clients do not enforce it.

## Local test release on Windows

1. Review and build the viewer files in `viewer/v1`. Keep the list in `viewer/sign-mobile.cjs`, the controller and any preview gateway in sync for new paths.
2. Run `.\viewer\sign-local.ps1 -Initialize` **once** from the backend repository. The test private key is stored under the current user's Windows DPAPI protection in `%LOCALAPPDATA%\TicketingViewerSigning\test-key.dpapi`. Processes running as this user may decrypt it. Use a separate release signer in production.
3. For all subsequent releases, including renewal, run `.\viewer\sign-local.ps1` without initialization. Use the same Windows account. Each release must have a strictly increasing version even if you are reverting code. Renew before the signed 90-day expiry.
4. Deploy the reviewed distribution, `viewer/v1/manifest.json` and the generated `viewer/v1/bundles/` together. Prefer an atomic directory switch. The manifest and bundles are release artifacts excluded from Git. Verify the served files through the public endpoint.
5. Build Flutter from the mobile project using the public settings file and the deployment's existing API origin.

```powershell
flutter build apk --debug "--dart-define-from-file=$env:LOCALAPPDATA\TicketingViewerSigning\public.json" "--dart-define=API_BASE_URL=$addr"
```

The public file provides `VIEWER_PUBLIC_KEY` (base64 of the raw 32-byte key) and `VIEWER_MIN_VERSION`. Builds without a valid pin cannot run server viewer code. The app remembers the greatest accepted version and payload digest in preferences. Clearing app data resets that record to the compiled minimum. Device time is used for expiry.

## Release registry

[profiles-v1.json](../src/main/resources/venue-viewer/profiles-v1.json) defines the v1 profile names and their ordered asset lists. Maven includes the registry in the backend classpath. [ViewerBundle](../src/main/java/com/eventticketing/catalog/dto/ViewerBundle.java) reads it once for profile selection and download routing. [pack-mobile.cjs](pack-mobile.cjs) uses the same file through [mobile-profiles.cjs](mobile-profiles.cjs). Run release commands from a complete checkout containing both directories.

- Every profile starts with the 2D `plan` assets. Each 3D renderer then appends the shared `scene` modules followed by its specific files.
- A 2D-only event selects `plan`. Events with 3D available select the exact renderer key for version 1. A missing, legacy or unknown renderer or an unsupported version preserves the null profile fallback.
- This registry belongs to release engineering. It does not register a signing key or authorize a new mobile asset. The independent signing allowlist in [sign-mobile.cjs](sign-mobile.cjs), backend file routes, gateway policy and client verification remain in effect.
- Review changes with `node --test viewer/mobile-profiles.test.cjs`, [ViewerBundleTest](../src/test/java/com/eventticketing/catalog/dto/ViewerBundleTest.java) and [ViewerControllerTest](../src/test/java/com/eventticketing/web/mobile/ViewerControllerTest.java). Update the compatibility snapshots deliberately when introducing profiles. Deploy matching backend and bundle releases when the registry changes.

## Mobile bundles

Signing creates raw and gzip variants from the same signed release. To rebuild
them from unchanged signed files, run `node viewer/pack-mobile.cjs` without
the signing key. Packaging fails if any included file differs from the manifest.

Both price and seat responses carry `viewerBundle`. The app requests
`GET /viewer/v1/bundles/{profile}.bin` once per map session. Allow that route
through the mobile proxy and preserve the content type and encoding. The plan
profile contains just the 2D shell. Switchable events use the venue profile
even on a 2D start. Each 3D profile contains the 2D renderer in `bridge.js`.
Older clients keep using the signed individual files.

The TVB1 binary format starts with four ASCII magic bytes, a 32-bit envelope
length, a 16-bit file count and the original signed manifest envelope.
Each entry contains a 16-bit UTF-8 path length, a path and the exact number
of bytes specified by the signed manifest. All integers are big-endian.
Flutter verifies the release and every included asset before exposing any
bytes to WebView. No extraction to device storage is required.

## Rotation

Ship a build containing the current pin and `VIEWER_NEXT_PUBLIC_KEY` before signing with a second key. Wait for adoption, then publish a higher version signed with the new key. Ship a subsequent build with only the new pin and raise its minimum version. Clients that only know the old key must update for the new release. Removing trust in a compromised key also requires a client update.

For production, keep private key operations separate from the serving host. The release CLI takes an increasing integer as its argument and a base64 PKCS#8 Ed25519 private key via standard input. Never pass private material to Flutter, source control, shell arguments or logs. Only the generated manifest and distribution belong on the server.
