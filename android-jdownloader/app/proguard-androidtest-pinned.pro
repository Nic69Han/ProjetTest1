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
