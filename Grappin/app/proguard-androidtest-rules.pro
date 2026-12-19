# Rules of the TEST APK of the minified variant (`-PminifiedTests=true`, see build.gradle.kts). AGP shrinks the instrumented-test APK
# with R8 too, against the already minified app. Nothing here ships: only the CI device suite uses it.

# androidx.test / JUnit refer to compile-time-only annotations that are not bundled.
-dontwarn com.google.errorprone.annotations.**
