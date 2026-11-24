# kraigkit-android — KraigKit for Android

App-agnostic Android library shared by Kraig's Android apps (the Android counterpart of iOS
KraigKit 0.3.1). Package / namespace: **`com.ktw.kraigkit`**. Private repository; consumed from
source (git submodule), never published to a registry.

- Android library at the repo root; `compileSdk` 36, `minSdk` 26, Java/Kotlin target 17.
- AGP 8.10.1, Kotlin 2.1.10 (Compose compiler plugin), Gradle 8.11.1 (wrapper).
- Coordinates: Gradle project **`:kraigkit`** in a host build; if a versioned artifact is ever
  needed, `com.ktw.kraigkit:kraigkit:<tag>` (not published today).
- No CI: GitHub Actions minutes are used up until 1 Dec 2026, and no workflows are added without
  Kraig's yes. Build and test locally.

## Build and test standalone

```bash
export JAVA_HOME=/opt/homebrew/opt/openjdk@17/libexec/openjdk.jdk/Contents/Home
export ANDROID_HOME=$HOME/Library/Android/sdk     # or sdk.dir in a gitignored local.properties
./gradlew test --warning-mode all                 # JVM unit tests, must be warning-free
./gradlew assembleDebug assembleRelease           # build/outputs/aar/
```

## The app-agnostic rule

- No host-app constants here: no product ids, no gameplay tuning or palette, no app display
  name or launcher strings, no campaign tokens, no What's New notes, no Firebase project ids.
- No imports from, or code in, any host app package.
- Every host-specific value comes in through `KraigKitConfig` (or a per-area config/interface
  parameter). Defaults are always *empty* or *off* (`null`), never one app's values.
- Guards: `AppAgnosticSourceTest` scans `src/main` (and `src/test` for host ids / Firebase values);
  `KitTreeAppAgnosticTest` scans the **whole tree** (sources, resources, build scripts, this
  README) for a host package, a host tuning type or a host display name; `KitStringsTest` keeps
  host names out of the kit strings; `KraigKitConfigTest` proves a config built from dummy ids
  works and the minimal config carries no product ids. Equivalent grep for the first host
  (brackets keep the grep from matching itself; must print nothing outside the guard tests):

  ```bash
  git grep -n -i -e 'com\.ktw\.b[o]ing' -e 'GameTun[i]ng' -e 'b[o]ing' -- . ':!src/test/java/com/ktw/kraigkit/*AppAgnostic*' ':!src/test/java/com/ktw/kraigkit/KitStringsTest.kt'
  ```

## Module map (iOS KraigKit 0.3.1 counterparts)

| Area | Package | iOS module | Role on Android |
|---|---|---|---|
| Logging | `logging` | KraigLogging | Categorized breadcrumbs; debug lines dropped in release; [A26] `LogRedactor` (iOS rules: emails, tokens, key-like secrets) and `RecentLog` (redacted ring buffer + host sink) |
| Crashlytics | `crashlytics` | KraigCrashlytics | [A27] `KraigCrashlytics`: `applyCollectionPolicy(enabled)` takes the host's toggle (+ debug / test gates, `CrashlyticsEnvironment`), sets Firebase's flag, clears the user id every time, deletes stored reports on opt-out; `breadcrumb` (a `RecentLog` sink, info and up) and `recordNonFatal` pass only while on; `setKey` remembered, sent only while on, scrubbed (`CrashlyticsKeySanitizer`). `CrashlyticsRecording` has **no user-id setter** (only `clearUserId`); `LiveCrashlytics` (the only `FirebaseCrashlytics` user) / `NoCrashlytics`. Hosts set the manifest key `firebase_crashlytics_collection_enabled = false` (`CrashlyticsCollection.MANIFEST_KEY`) |
| Firebase | `firebase` | KraigFirebase (`FirebaseBootstrap`) | Shared Firebase bootstrap |
| App Check | `appcheck` | KraigAppCheck | Fresh limited-use token per sensitive call; Play Integrity in release, debug provider in debug; [A26] `KraigAppCheck.install` (host passes the debug factory, a debug-only dependency; auto-refresh off), `KraigAppCheck.limitedUseTokens` |
| Feedback | `feedback` | KraigFeedback | [A26] `FeedbackSender` (draft kept on failure, message scrubbed and never logged), `FeedbackRateLimit` (iOS default 30 s + 8/24 h; host may add windows), `KeyValueFeedbackStore` (rate-limit key rotates after 1 h idle; no install id), `CallableFeedbackTransport` (callable protocol over HTTPS, one fresh limited-use App Check token per send, `X-Firebase-AppCheck`), `FeedbackFailureDetail` (code line + iOS classification), `FeedbackFormView` (Compose: Send top-right, 24/16/12 pt, box ≥ 96 pt, 1.75 s checkmark then close); host passes project, region, function, context lines, diagnostics gate. No mail fallback |
| Billing | `store` | KraigStoreKit | Play Billing: products, purchase, entitlements, restore, pending; `StoreTransactionUpdate` (approvals / revokes), `presentCodeRedemption`; `FakeStoreClient` (in-memory, tests and host debug builds) and `UnavailableStoreClient` (no store: no products, purchases fail, entitlements unknown) [A22]; [A23] `PlayBillingStoreClient` (host `StoreConfig` ids + one-time / consumable types, Play's `formattedPrice`, acknowledge / consume, pending → owned, refunds and redeemed codes as `StoreTransactionUpdate`s on each sync incl. return to the foreground, Play's redeem screen, `unavailableProductIds`, `EntitlementCache`) on a `BillingGateway`: `PlayBillingGateway` (Billing Library 9.1.0; the only file importing it) or `FakeBillingGateway` (tests) |
| Share | `share` | KraigShare | [A25] `ShareLinkConfig` (host's App Links host, `StoreFallback` builder: `playStore(package)` / `appStore(id)` helpers, `pt`), `ShareLinkBuilder` (App Link / store fallback / `caption — link`), `ShareCampaign` (`PerDestination` `share-<slug>` or `Exact`), `ShareDestination`, `ShareRouting` + `ShareTargets` (per-package `ct` and card: Stories / TikTok get the 9:16 card), `AppLinkMatcher` (https, exact host, path ± trailing slash, query values), `ShareSheet` (one `ACTION_SEND` + `EXTRA_REPLACEMENT_EXTRAS` per known package, chosen-target report → `ShareEvents`, Save Image custom action on Android 14+ via MediaStore, cards shared through `KraigShareFileProvider` from `cache/kraigkit_share/`). The host passes host, paths, copy and draws its own cards |
| Rating | `rating` | KraigRating | [A28] `RatingPolicy` (every threshold from the host, **no defaults**: significant events per version, minimum launches, cooldown, once per version, first-launch suppression, settle delay, quiet period), `RatingGate` (`noteLaunch`, `recordSignificantEvent`, `notePurchase` / `noteError`, `eligibility` / `shouldAsk(RatingMoment)`, `ask(requester, moment)` records the prompt and calls Play; per-version counts reset on a new version; store read each call), `RatingMoment` (host's happy predicate, visible, settled seconds), `RatingQuietPeriods` (in memory, thread-safe, `errorWatcher` log sink), `RatingSnapshot` (+ one-line codec), `MemoryRatingStore` / `SharedPreferencesRatingStore`, `PlayReviewRequester` on a `ReviewGateway`: `PlayReviewGateway` (Play review 2.0.2; the only file importing it) or `FakeReviewGateway`. No pre-prompt, no quota of its own |
| What's New | `whatsnew` | KraigWhatsNew | `WhatsNew`: show the host's notes once per `major.minor` version that has notes, after an upgrade only (first install / downgrade record the version; `showsOnFirstInstall` opt-in), marked seen when presented on a host-approved safe screen (`presentIfSafe`); `WhatsNewTracker`, `WhatsNewVersion`; stores: `SharedPreferencesWhatsNewStore` (host key), `MemoryWhatsNewStore`, or the host's own `WhatsNewVersionStoring`; `WhatsNewView` (Compose, no buttons; host's sheet chrome) in the host's `WhatsNewStyle` |
| More Apps | `moreapps` | KraigMoreApps | [A29] **No built-in catalog**: the host passes `MoreApp`s (name, slug, tagline, optional Play `applicationId`, App Store id, iOS bundle id) in `MoreAppsConfig` with its `ct`; `MoreAppsCatalog.entries` hides the host (by Play id or iOS bundle id) and later duplicates replace earlier ones; `MoreAppsCampaign` (`<slug>-moreapps`); `MoreAppsOpening` (installed app → `LaunchApp`, else Play listing with `referrer=ct…`, else App Store `?ct=…&mt=8` unless the host sets `MoreAppsConfig.allowsAppStoreFallback = false` (Play-only: entries without a Play id are not listed, `hasVisibleEntries` lets the host hide its row), else a stub with no button; Open / View); `AppStoreArtworkLookup` + `MoreAppsMetadataLoader` (iTunes lookup for App Store-fallback rows only, record + icon cached a day per id/country/language in `cache/kraigkit_moreapps/`, stale record kept on failure; Play has no public lookup); `MoreAppsDisplay` (host → live → bundled, genre · ★ rating when count ≥ 1); `MoreAppsView` (Compose list, host's sheet chrome, `MoreAppsStyle`), `AndroidMoreAppsSystem` (host lists Play ids under `<queries>`). Never a banner |
| Haptics | `haptics` | (host `HapticPlayer`) | `HapticEngine` + `VibratorHapticEngine`: impact styles, notifications, named timelines rendered as waveforms (`HapticRendering`, documented approximation); honours system touch feedback; host supplies patterns, intensities and its own toggle |
| Sound | `sound` | (host `SoundPlayer`) | `SoundEngine` + `AssetSoundPlayer`: preloaded SoundPool, pool + exclusive voices, rate, missing files reported; host picks files/volumes |
`KraigKit` / `KraigKitConfig` / `HostApp` (package root) carry the host's identity and the
per-area configs; `StandaloneRepoTest` keeps this repo buildable on its own and includable by a host.

## Strings

Kit copy that is not host-branded lives in `src/main/res/values*/strings_kraigkit.xml` (names
`kraigkit_*`) in English + es, pt-BR, fr, de, it, ja, ko, zh-Hans, zh-Hant, ru, with the iOS
KraigKit text and translations. `WhatsNewView`'s `title` defaults to `kraigkit_whatsnew_title`.
Never put a host name in them (`KitStringsTest`); hosts pass their own app name and copy.

## Using it from a host app

Source dependency (today): the kit repo as a git submodule at `kraigkit/`, included as a Gradle
project, so builds stay local and the host pins an exact kit commit.

```bash
git submodule add https://github.com/KraigWastlund/kraigkit-android.git kraigkit
git clone --recurse-submodules <host repo>     # fresh clones
git submodule update --init                     # existing clones
```

```kotlin
// host settings.gradle.kts (the host's root build declares AGP / Kotlin / Compose plugin versions)
include(":kraigkit")
// host app/build.gradle.kts
dependencies { implementation(project(":kraigkit")) }
```

Gradle ignores this repo's `settings.gradle.kts` when it is a host subproject, so the host's
plugin versions win; keep them equal to the ones pinned here. To move the kit forward: commit and
push here, then in the host `git -C kraigkit pull` (or check out a tag) and commit the new
submodule pointer. Later, a host can switch to a tagged version (e.g. `v0.4.0`) without code
changes, since the module name and namespace stay `:kraigkit` / `com.ktw.kraigkit`.

### Supplying host config

```kotlin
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

Per area the host also passes: Crashlytics its Crash Reports toggle (and sets the manifest key
`firebase_crashlytics_collection_enabled = false`); App Check its debug provider factory from a
debug-only dependency; Feedback its Firebase project, region, callable name, context lines and
diagnostics gate; Share its App Links host, paths, copy and cards; Rating a full `RatingPolicy`
(no defaults); What's New its notes, store key and `WhatsNewStyle`; More Apps its catalog, `ct`
and `<queries>` Play ids; Haptics / Sound its patterns, files and toggles. The host keeps those
constants in its own module.

## History

Extracted from the first host app's in-repo `:kraigkit` module with `git subtree split`, so the
commits before the extraction keep their original messages; their `#N` references point at the
host repo's issues, not this repo's.
