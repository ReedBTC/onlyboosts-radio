# secp256k1-kmp ships no shrinker rules: its JNI loader is found by reflection and its native methods are bound
# by name, so neither may be renamed or removed. It holds every signature and key derivation in the app.
-keep class fr.acinq.secp256k1.** { *; }

# A problem report (ProblemReport.kt) names the code that was running when the app stopped. Line numbers are kept so
# that a trace from a release build can be read back with that build's mapping file, which scripts/drop.sh keeps
# beside the APK. Source file names are not kept.
-keepattributes SourceFile,LineNumberTable
-renamesourcefileattribute SourceFile
