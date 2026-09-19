# R8 keep rules for the release build.
#
# The AndroidX, Kotlin, Kotlinx, Retrofit, OkHttp, Room, Hilt, Coil and Media3
# artifacts ship their own consumer rules, and AGP applies the optimized default
# rules. Add a narrow, member-level rule here only after a reproducible runtime
# failure; blanket keeps for whole packages defeat shrinking and obfuscation.