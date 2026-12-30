# TempoMoi

App de listes, routines et rappels pour iOS et Android. La logique est en Rust, les écrans sont natifs (SwiftUI et Jetpack Compose).

| Dossier | Contenu |
| --- | --- |
| `core/` | Logique, base SQLite et tests |
| `ffi/` | Interface exposée à Swift et Kotlin avec UniFFI |
| `ios/` | App SwiftUI |
| `android/` | App Jetpack Compose |
| `docs/INTERFACE.md` | Ce que les deux apps partagent |
| `docs/publication/` | Fiches des boutiques et règles de confidentialité |

## Compiler

```sh
cargo test              # cœur Rust
scripts/android.sh      # puis : cd android && ./gradlew assembleDebug
scripts/ios.sh          # sur un Mac, puis : cd ios && xcodegen && open TempoMoi.xcodeproj
```
