# Engine models are serialized with kotlinx.serialization (its own rules ship in the library).
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# InnerTubeX + QuackJS (stream resolution, cipher solver): the library is kept whole so R8 cannot strip the
# reflection-heavy player-cipher and serialization paths.
-keep class com.metrolist.innertubex.** { *; }
-dontwarn com.metrolist.innertubex.**
-keep class com.metrolist.quackjs.** { *; }
-dontwarn com.metrolist.quackjs.**

# The PoToken WebView's JavaScript bridge is called by name from the page; Android's default rules cover
# @JavascriptInterface, but keep it explicit so obfuscation can never orphan a mint request.
-keepclassmembers class * { @android.webkit.JavascriptInterface <methods>; }

# ONNX Runtime (poster cut-out) is called from native code by class and method name.
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**

# Spotify's sign-in and library services are read and written by hand on protobuf-javalite's streams; the library
# reaches for sun.misc.Unsafe and the Android platform's optional classes, which R8 reports as missing.
-dontwarn com.google.protobuf.**
-keep class com.google.protobuf.CodedInputStream { *; }
-keep class com.google.protobuf.CodedOutputStream { *; }

# Kuromoji (Japanese romanization of lyrics) loads its dictionary classes reflectively.
-keep class com.atilika.kuromoji.** { *; }
-dontwarn com.atilika.kuromoji.**

# NewPipeExtractor (video mode's second extractor) and the pieces it drives: R8 cannot see the extractor's service
# catalogue, its per-service class lookups, or nanojson/jsoup parsing by name, so they are kept whole like InnerTubeX.
# Rhino compiles and runs YouTube's player JavaScript and binds Java classes into it reflectively; its desktop-only
# paths (JSR-223, java.beans, dynalink) name classes Android does not ship — R8 reports them as missing.
-keep class org.schabi.newpipe.** { *; }
-dontwarn org.schabi.newpipe.**
-keep class com.grack.nanojson.** { *; }
-keep class org.jsoup.** { *; }
-keep class org.mozilla.javascript.** { *; }
-keep class org.mozilla.classfile.** { *; }
-dontwarn org.mozilla.javascript.**
-dontwarn java.beans.**
-dontwarn java.lang.management.**
-dontwarn javax.script.**
-dontwarn jdk.dynalink.**

# ZXing (PC sync QR) is plain Java with nothing reflective: R8 keeps only the QR reader the scanner calls (the other
# barcode formats were kept whole before, about ... of dex for nothing).
