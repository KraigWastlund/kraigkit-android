# :kraigkit — Android KraigKit

App-agnostic Android library shared by Kraig's apps. Boing is the first host; RideSpeed and
Lost in Spacey Android ports will reuse it. Package / namespace: **`com.ktw.kraigkit`**.

## The app-agnostic rule

- No host-app constants here: no product ids, no gameplay tuning or palette, no app display
  name or launcher strings, no campaign tokens, no What's New notes, no Firebase project ids.
- No imports from, or code in, any host app package (for Boing: `com.ktw.boing`).
- Every host-specific value comes in through `KraigKitConfig` (or a per-area config/interface
  parameter). Defaults are always *empty* or *off* (`null`), never one app's values.
- `AppAgnosticSourceTest` scans `src/main` for host-app references; `KraigKitConfigTest`
  proves a config built from caller-supplied dummy ids works and that the minimal config
  carries no product ids.

## Areas (iOS KraigKit 0.3.1 counterparts)

| Package | iOS module | Role on Android |
|---|---|---|
| `logging` | KraigLogging | Categorized breadcrumbs; debug lines dropped in release; [A26] `LogRedactor` (iOS rules: emails, tokens, key-like secrets) and `RecentLog` (redacted ring buffer + host sink) |
| `crashlytics` | KraigCrashlytics | [A27] `KraigCrashlytics`: `applyCollectionPolicy(enabled)` takes the host's toggle (+ debug / test gates, `CrashlyticsEnvironment`), sets Firebase's flag, clears the user id every time, deletes stored reports on opt-out; `breadcrumb` (a `RecentLog` sink, info and up) and `recordNonFatal` pass only while on; `setKey` remembered, sent only while on, scrubbed (`CrashlyticsKeySanitizer`). `CrashlyticsRecording` has **no user-id setter** (only `clearUserId`); `LiveCrashlytics` (the only `FirebaseCrashlytics` user) / `NoCrashlytics`. Hosts set the manifest key `firebase_crashlytics_collection_enabled = false` (`CrashlyticsCollection.MANIFEST_KEY`) |
| `firebase` | KraigFirebase (`FirebaseBootstrap`) | Shared Firebase bootstrap |
| `appcheck` | KraigAppCheck | Fresh limited-use token per sensitive call; Play Integrity in release, debug provider in debug; [A26] `KraigAppCheck.install` (host passes the debug factory, a debug-only dependency; auto-refresh off), `KraigAppCheck.limitedUseTokens` |
| `feedback` | KraigFeedback | [A26] `FeedbackSender` (draft kept on failure, message scrubbed and never logged), `FeedbackRateLimit` (iOS default 30 s + 8/24 h; host may add windows), `KeyValueFeedbackStore` (rate-limit key rotates after 1 h idle; no install id), `CallableFeedbackTransport` (callable protocol over HTTPS, one fresh limited-use App Check token per send, `X-Firebase-AppCheck`), `FeedbackFailureDetail` (code line + iOS classification), `FeedbackFormView` (Compose: Send top-right, 24/16/12 pt, box ≥ 96 pt, 1.75 s checkmark then close); host passes project, region, function, context lines, diagnostics gate. No mail fallback |
| `store` | KraigStoreKit | Play Billing: products, purchase, entitlements, restore, pending; `StoreTransactionUpdate` (approvals / revokes), `presentCodeRedemption`; `FakeStoreClient` (in-memory, tests and host debug builds) and `UnavailableStoreClient` (no store: no products, purchases fail, entitlements unknown) [A22]; [A23] `PlayBillingStoreClient` (host `StoreConfig` ids + one-time / consumable types, Play's `formattedPrice`, acknowledge / consume, pending → owned, refunds and redeemed codes as `StoreTransactionUpdate`s on each sync incl. return to the foreground, Play's redeem screen, `unavailableProductIds`, `EntitlementCache`) on a `BillingGateway`: `PlayBillingGateway` (Billing Library 9.1.0; the only file importing it) or `FakeBillingGateway` (tests) |
| `share` | KraigShare | [A25] `ShareLinkConfig` (host's App Links host, `StoreFallback` builder: `playStore(package)` / `appStore(id)` helpers, `pt`), `ShareLinkBuilder` (App Link / store fallback / `caption — link`), `ShareCampaign` (`PerDestination` `share-<slug>` or `Exact`), `ShareDestination`, `ShareRouting` + `ShareTargets` (per-package `ct` and card: Stories / TikTok get the 9:16 card), `AppLinkMatcher` (https, exact host, path ± trailing slash, query values), `ShareSheet` (one `ACTION_SEND` + `EXTRA_REPLACEMENT_EXTRAS` per known package, chosen-target report → `ShareEvents`, Save Image custom action on Android 14+ via MediaStore, cards shared through `KraigShareFileProvider` from `cache/kraigkit_share/`). The host passes host, paths, copy and draws its own cards |
| `rating` | KraigRating | [A28] `RatingPolicy` (every threshold from the host, **no defaults**: significant events per version, minimum launches, cooldown, once per version, first-launch suppression, settle delay, quiet period), `RatingGate` (`noteLaunch`, `recordSignificantEvent`, `notePurchase` / `noteError`, `eligibility` / `shouldAsk(RatingMoment)`, `ask(requester, moment)` records the prompt and calls Play; per-version counts reset on a new version; store read each call), `RatingMoment` (host's happy predicate, visible, settled seconds), `RatingQuietPeriods` (in memory, thread-safe, `errorWatcher` log sink), `RatingSnapshot` (+ one-line codec), `MemoryRatingStore` / `SharedPreferencesRatingStore`, `PlayReviewRequester` on a `ReviewGateway`: `PlayReviewGateway` (Play review 2.0.2; the only file importing it) or `FakeReviewGateway`. No pre-prompt, no quota of its own |
| `whatsnew` | KraigWhatsNew | `WhatsNew`: show the host's notes once per `major.minor` version that has notes, after an upgrade only (first install / downgrade record the version; `showsOnFirstInstall` opt-in), marked seen when presented on a host-approved safe screen (`presentIfSafe`); `WhatsNewTracker`, `WhatsNewVersion`; stores: `SharedPreferencesWhatsNewStore` (host key), `MemoryWhatsNewStore`, or the host's own `WhatsNewVersionStoring`; `WhatsNewView` (Compose, no buttons; host's sheet chrome) in the host's `WhatsNewStyle` |
| `moreapps` | KraigMoreApps | [A29] **No built-in catalog**: the host passes `MoreApp`s (name, slug, tagline, optional Play `applicationId`, App Store id, iOS bundle id) in `MoreAppsConfig` with its `ct`; `MoreAppsCatalog.entries` hides the host (by Play id or iOS bundle id) and later duplicates replace earlier ones; `MoreAppsCampaign` (`<slug>-moreapps`); `MoreAppsOpening` (installed app → `LaunchApp`, else Play listing with `referrer=ct…`, else App Store `?ct=…&mt=8` unless the host sets `MoreAppsConfig.allowsAppStoreFallback = false` (Play-only: entries without a Play id are not listed, `hasVisibleEntries` lets the host hide its row), else a stub with no button; Open / View); `AppStoreArtworkLookup` + `MoreAppsMetadataLoader` (iTunes lookup for App Store-fallback rows only, record + icon cached a day per id/country/language in `cache/kraigkit_moreapps/`, stale record kept on failure; Play has no public lookup); `MoreAppsDisplay` (host → live → bundled, genre · ★ rating when count ≥ 1); `MoreAppsView` (Compose list, host's sheet chrome, `MoreAppsStyle`), `AndroidMoreAppsSystem` (host lists Play ids under `<queries>`). Never a banner |
| `haptics` | (host `HapticPlayer`) | `HapticEngine` + `VibratorHapticEngine`: impact styles, notifications, named timelines rendered as waveforms (`HapticRendering`, documented approximation); honours system touch feedback; host supplies patterns, intensities and its own toggle |
| `sound` | (host `SoundPlayer`) | `SoundEngine` + `AssetSoundPlayer`: preloaded SoundPool, pool + exclusive voices, rate, missing files reported; host picks files/volumes |

As of [A02] these are config types and interfaces only; later issues implement them here
(the app-specific wiring stays in the host app module).

## Strings ([A21])

Kit copy that is not host-branded lives in `src/main/res/values*/strings_kraigkit.xml` (names
`kraigkit_*`) in English + es, pt-BR, fr, de, it, ja, ko, zh-Hans, zh-Hant, ru, with the iOS
KraigKit text and translations. `WhatsNewView`'s `title` defaults to `kraigkit_whatsnew_title`.
Never put a host name in them (`KitStringsTest`); hosts pass their own app name and copy.

## Wiring it into a host app

```kotlin
// settings.gradle.kts:      include(":kraigkit")
// app/build.gradle.kts:     implementation(project(":kraigkit"))

val kitConfig = KraigKitConfig(
    host = HostApp(
        applicationId = BuildConfig.APPLICATION_ID,
        displayName = getString(R.string.app_name),
        versionName = BuildConfig.VERSION_NAME,
        versionCode = BuildConfig.VERSION_CODE.toLong(),
        isDebugBuild = BuildConfig.DEBUG,
    ),
    store = StoreConfig(nonConsumableProductIds = setOf(/* host ids */)),
    moreApps = MoreAppsConfig(catalog = /* host's MoreApp list */, campaignToken = MoreAppsCampaign.token("slug")),
    // ...other areas as the host needs them
)
```

The host keeps its own constants (product ids, copy, notes, thresholds) in its own module and
passes them in.

## Future: standalone repo

This module will be **extracted to its own standalone Android KraigKit repo** ([A32]) before
the RideSpeed / Lost in Spacey Android ports. Keep it free of host references so the move is a
straight copy. Do not create that repo or publish the library from here.
