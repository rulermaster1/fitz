# Third-party notices

Fitz is licensed under the GNU General Public License v3.0 or later (see [LICENSE](LICENSE)). It includes or uses
the following third-party components, each under its own license.

## Bundled libraries

| Component | License |
|---|---|
| Jetpack Compose (UI, Foundation, Material 3, Material Icons Extended) | Apache-2.0 |
| AndroidX Activity, Core KTX, Lifecycle, SavedState, DataStore, WorkManager | Apache-2.0 |
| Kotlin standard library, kotlinx.coroutines, kotlinx.serialization | Apache-2.0 |
| OkHttp | Apache-2.0 |
| jsoup | MIT |

Apache-2.0 components are compatible with GPLv3. Their license text is available at
<https://www.apache.org/licenses/LICENSE-2.0>.

## Fonts

Bundled in `app/src/main/res/font` and `app/src/main/assets/fonts`, each under the SIL Open Font License 1.1 (full
texts in `app/src/main/assets/fonts/OFL-*.txt`):

- **Fraunces** — Copyright The Fraunces Project Authors
- **Figtree** — Copyright The Figtree Project Authors
- **Martian Mono** — Copyright The Martian Mono Project Authors

## Downloaded at runtime (not bundled)

- **Pyodide** (Mozilla Public License 2.0) — fetched from jsDelivr the first time the Python tool is used.

## Test-only

- JUnit 4 (Eclipse Public License 1.0) — used for unit tests, not shipped in the app.

## Acknowledgements

Fitz was inspired by [OpenPhoneUse](https://github.com/joungminsung/OpenPhoneUse) (MIT), whose accessibility-based
approach to phone automation showed what was possible. Fitz is an independent implementation.
