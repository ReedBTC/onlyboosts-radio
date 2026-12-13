# secp256k1-kmp ships no shrinker rules: its JNI loader is found by reflection and its native methods are bound
# by name, so neither may be renamed or removed. It holds every signature and key derivation in the app.
-keep class fr.acinq.secp256k1.** { *; }
