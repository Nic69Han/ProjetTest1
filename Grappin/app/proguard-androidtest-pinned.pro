# Hand-written companion of the generated proguard-androidtest-keep.pro (`minifiedDebug` only).
# For these few members the mapping AGP applies to the test APK does not reach the call (the members are overridden or inlined by R8
# and the test APK keeps the ORIGINAL name: found with the dex reference check of TESTING.md), so their names must not change.
-keepclassmembers class okhttp3.internal.platform.Platform {
    public void afterHandshake(javax.net.ssl.SSLSocket);
    public void configureTlsExtensions(javax.net.ssl.SSLSocket,java.lang.String,java.util.List);
    public java.lang.String getSelectedProtocol(javax.net.ssl.SSLSocket);
}
-keepclassmembers class okhttp3.WebSocketListener { public void onOpen(okhttp3.WebSocket,okhttp3.Response); }
-keepclassmembers class androidx.compose.ui.input.pointer.util.VelocityTrackerKt { public static boolean getVelocityTrackerStrategyUseImpulse(); }

# Classes of the test APK (Compose UI test, coroutines test dispatchers, lifecycle observers...) IMPLEMENT interfaces and abstract
# classes of libraries shared with the app. The test APK is not minified, so those implementations keep the original method names
# (e.g. CoroutineContext.Element.getKey()): if the app renames the interface method, the call from the app lands on an abstract
# method (AbstractMethodError seen on CI). Keep the NAMES of the methods of these library types; unused members are still removed.
-keepclassmembers,allowshrinking interface kotlin.** { <methods>; }
-keepclassmembers,allowshrinking abstract class kotlin.** { abstract <methods>; }
-keepclassmembers,allowshrinking interface kotlinx.coroutines.** { <methods>; }
-keepclassmembers,allowshrinking abstract class kotlinx.coroutines.** { abstract <methods>; }
-keepclassmembers,allowshrinking interface androidx.compose.** { <methods>; }
-keepclassmembers,allowshrinking abstract class androidx.compose.** { abstract <methods>; }
-keepclassmembers,allowshrinking interface androidx.lifecycle.** { <methods>; }
-keepclassmembers,allowshrinking interface androidx.activity.** { <methods>; }
-keepclassmembers,allowshrinking interface androidx.test.** { <methods>; }

# Keeping the method names is not enough: the test APK's implementations also use the ORIGINAL type names in their signatures
# (getKey() returns kotlin.coroutines.CoroutineContext$Key, not the obfuscated name), so the class names of the libraries whose
# types the test APK implements must stay too (test variant only).
-keepnames class kotlin.**
-keepnames class kotlinx.coroutines.**
-keepnames class androidx.compose.**
-keepnames class androidx.lifecycle.**
-keepnames class androidx.activity.**
