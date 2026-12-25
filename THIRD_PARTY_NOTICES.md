# Third-party notices

Talenta uses the libraries below. Every library in `gradle/libs.versions.toml` must be listed here (`GuardrailTest.everyDependencyHasALicenseEntry` enforces this). Check a library's license before adding it.

## Shipped in the app

| Library (Maven module) | License | Notes |
|---|---|---|
| `androidx.core:core-ktx` | Apache-2.0 | AndroidX |
| `androidx.activity:activity-compose` | Apache-2.0 | AndroidX |
| `androidx.lifecycle:lifecycle-runtime-compose` | Apache-2.0 | AndroidX |
| `androidx.lifecycle:lifecycle-viewmodel-compose` | Apache-2.0 | AndroidX |
| `androidx.navigation:navigation-compose` | Apache-2.0 | AndroidX |
| `androidx.datastore:datastore-preferences` | Apache-2.0 | AndroidX |
| `androidx.exifinterface:exifinterface` | Apache-2.0 | AndroidX |
| `androidx.compose:compose-bom` | Apache-2.0 | Version alignment only |
| `androidx.compose.ui:ui` | Apache-2.0 | Jetpack Compose |
| `androidx.compose.ui:ui-graphics` | Apache-2.0 | Jetpack Compose |
| `androidx.compose.ui:ui-tooling-preview` | Apache-2.0 | Jetpack Compose |
| `androidx.compose.material3:material3` | Apache-2.0 | Material 3 components |
| `androidx.compose.material:material-icons-extended` | Apache-2.0 | Google Material Icons (the same icon family Angular Material uses) |
| `com.google.dagger:hilt-android` | Apache-2.0 | Dependency injection |
| `androidx.hilt:hilt-lifecycle-viewmodel-compose` | Apache-2.0 | AndroidX |
| `androidx.room:room-runtime` | Apache-2.0 | Database |
| `androidx.room:room-ktx` | Apache-2.0 | Database |
| `sh.calvin.reorderable:reorderable` | Apache-2.0 | Drag to rearrange categories (Calvin Liang, github.com/Calvin-LL/Reorderable); added in 0.3.0, no permissions |
| `org.jetbrains.kotlinx:kotlinx-serialization-json` | Apache-2.0 | Backup files |
| `org.jetbrains.kotlinx:kotlinx-coroutines-core` | Apache-2.0 | Used by `:core:domain`. |
| `org.jetbrains.kotlinx:kotlinx-coroutines-android` | Apache-2.0 | |
| `androidx.biometric:biometric` | Apache-2.0 | AndroidX. Fingerprint / phone PIN prompt for Private mode. |
| `org.jetbrains.kotlinx:kotlinx-coroutines-play-services` | Apache-2.0 | Awaits Google Play services tasks (sign-in). |
| `com.google.android.gms:play-services-auth` | **Proprietary**: Android Software Development Kit License | Google sign-in and Drive authorization for family sync. Free to use but **not open source**. Used only when the user turns on family sync. |
| `com.google.mlkit:text-recognition` | **Proprietary**: ML Kit Terms of Service and Google APIs Terms of Service | Free to use but **not open source**. Bundled on-device model, so no download is needed. Its network permissions and usage-statistics service are removed in the manifest. Because of this dependency, the app can't be listed on F-Droid. |

## Icons (shipped in the app)

| Icons (`app/src/main/res/drawable`) | Source | License |
|---|---|---|
| `ic_bookmark`, `ic_box`, `ic_house`, `ic_layout_dashboard`, `ic_settings`, `ic_shopping_basket` | Lucide | ISC, Copyright (c) 2026 Lucide Icons and Contributors |
| `ic_calendar`, `ic_chevron_right`, `ic_search` | Lucide, listed there as derived from Feather | ISC as above, and MIT, Copyright (c) 2013-present Cole Bemis |
| `ic_alert_circle`, `ic_alert_octagon`, `ic_receipt` | Tabler Icons | MIT, Copyright (c) 2020-2026 Paweł Kuna |
| `ic_bar_chart` | Drawn for Talenta | - |

The icons were converted to Android vector drawables.

Lucide license:

```
ISC License

Copyright (c) 2026 Lucide Icons and Contributors

Permission to use, copy, modify, and/or distribute this software for any
purpose with or without fee is hereby granted, provided that the above
copyright notice and this permission notice appear in all copies.

THE SOFTWARE IS PROVIDED "AS IS" AND THE AUTHOR DISCLAIMS ALL WARRANTIES
WITH REGARD TO THIS SOFTWARE INCLUDING ALL IMPLIED WARRANTIES OF
MERCHANTABILITY AND FITNESS. IN NO EVENT SHALL THE AUTHOR BE LIABLE FOR
ANY SPECIAL, DIRECT, INDIRECT, OR CONSEQUENTIAL DAMAGES OR ANY DAMAGES
WHATSOEVER RESULTING FROM LOSS OF USE, DATA OR PROFITS, WHETHER IN AN
ACTION OF CONTRACT, NEGLIGENCE OR OTHER TORTIOUS ACTION, ARISING OUT OF
OR IN CONNECTION WITH THE USE OR PERFORMANCE OF THIS SOFTWARE.

---

The following Lucide icons are derived from the Feather project:

airplay, alert-circle, alert-octagon, alert-triangle, aperture, arrow-down-circle, arrow-down-left, arrow-down-right, arrow-down, arrow-left-circle, arrow-left, arrow-right-circle, arrow-right, arrow-up-circle, arrow-up-left, arrow-up-right, arrow-up, at-sign, calendar, cast, check, chevron-down, chevron-left, chevron-right, chevron-up, chevrons-down, chevrons-left, chevrons-right, chevrons-up, circle, clipboard, clock, code, columns, command, compass, corner-down-left, corner-down-right, corner-left-down, corner-left-up, corner-right-down, corner-right-up, corner-up-left, corner-up-right, crosshair, database, divide-circle, divide-square, dollar-sign, download, external-link, feather, frown, hash, headphones, help-circle, info, italic, key, layout, life-buoy, link-2, link, loader, lock, log-in, log-out, maximize, meh, minimize, minimize-2, minus-circle, minus-square, minus, monitor, moon, more-horizontal, more-vertical, move, music, navigation-2, navigation, octagon, pause-circle, percent, plus-circle, plus-square, plus, power, radio, rss, search, server, share, shopping-bag, sidebar, smartphone, smile, square, table-2, tablet, target, terminal, trash-2, trash, triangle, tv, type, upload, x-circle, x-octagon, x-square, x, zoom-in, zoom-out

The MIT License (MIT) (for the icons listed above)

Copyright (c) 2013-present Cole Bemis

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

Tabler Icons license:

```
MIT License

Copyright (c) 2020-2026 Paweł Kuna

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## Build and test only (not shipped)

| Library (Maven module) | License |
|---|---|
| `androidx.compose.ui:ui-tooling` | Apache-2.0 (debug builds only) |
| `androidx.compose.ui:ui-test-junit4` | Apache-2.0 |
| `androidx.compose.ui:ui-test-manifest` | Apache-2.0 |
| `com.google.dagger:hilt-compiler` | Apache-2.0 |
| `androidx.room:room-compiler` | Apache-2.0 |
| `androidx.room:room-testing` | Apache-2.0 |
| `org.jetbrains.kotlinx:kotlinx-coroutines-test` | Apache-2.0 |
| `junit:junit` | EPL-1.0 |
| `androidx.test:core` | Apache-2.0 |
| `androidx.test.ext:junit` | Apache-2.0 |
| `androidx.test:runner` | Apache-2.0 |
| `org.robolectric:robolectric` | MIT |

Gradle plugins (Android Gradle Plugin, Kotlin, KSP, Hilt, Room) are Apache-2.0. The shared build setup (`build-logic`) compiles against `com.android.tools.build:gradle-api` and `org.jetbrains.kotlin:kotlin-gradle-plugin` (Apache-2.0); both run on the build machine only and are not part of the app.

Transitive dependencies are pulled in by the libraries above. ML Kit brings Google Play services components, which are covered by Google's terms. Run `gradlew :app:dependencies --configuration releaseRuntimeClasspath` to list them.
