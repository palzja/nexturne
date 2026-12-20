plugins {
    id("com.android.application")
    kotlin("plugin.compose")
    kotlin("plugin.serialization")
    id("com.google.devtools.ksp")
    id("androidx.room")
    id("app.cash.licensee")
}

room {
    schemaDirectory("$projectDir/schemas")
}

// the beta number (gradle.properties): every beta APK gets its own version, so the phone (and its install scanner)
// sees each one as a new version
val nocturneBeta: Int = (findProperty("nocturneBeta") as String).trim().toInt()

@Suppress("UNCHECKED_CAST")
licensee {
    (rootProject.extra["permissiveLicences"] as List<String>).forEach { allow(it) }
    // MaterialKolor and its Material Color Utilities port only, at the pinned version: their POMs name no licence id
    // (docs/LICENCES-AUDIT.md). MaterialKolor itself is MIT (its LICENSE at tag 5.0.1); the material-color-utilities
    // module is Google's Apache-2.0 code converted to Kotlin (MaterialKolor README at tag 5.0.1, section License),
    // although its POM says MIT. Both are permissive; licenses/components.json lists each with its real licence.
    listOf("material-kolor", "material-kolor-android").forEach {
        allowDependency("com.materialkolor", it, "5.0.1") { because("MIT, LICENSE of jordond/MaterialKolor at tag 5.0.1") }
    }
    // Concentus (pure-Java Opus decoder of the engine's chord analysis): its POM names its licence only "LICENSE"; that file
    // (lostromb/concentus, the Opus codec licence) is BSD-3-Clause. licenses/components.json lists it with that licence.
    allowDependency("io.github.jaredmdobson", "concentus", "1.0.2") { because("BSD-3-Clause, LICENSE of lostromb/concentus (Opus codec licence)") }
    // InnerTubeX and QuackJS: both GPL-3.0 (the whole app is a GPL-3.0 fork — NOTICE.md and licenses/components.json credit
    // them with the full text). Their POMs carry the licence as a URL only (no SPDX id), so they would fail the permissive
    // allow-list without this. innertubex-android pulls in both the common `quackjs` and the `quackjs-android` variant.
    allowDependency("com.github.MetrolistGroup.innertubex", "innertubex-android", "v0.13.2") { because("GPL-3.0, LICENSE of MetrolistGroup/innertubex at v0.13.2") }
    allowDependency("com.github.MetrolistGroup.quackjs", "quackjs", "0.1.4") { because("GPL-3.0, LICENSE of MetrolistGroup/quackjs at 0.1.4") }
    allowDependency("com.github.MetrolistGroup.quackjs", "quackjs-android", "0.1.4") { because("GPL-3.0, LICENSE of MetrolistGroup/quackjs at 0.1.4") }
    // Video mode's second extractor (NewPipeExtractor, GPL-3.0) and the two libraries it drives the player JavaScript
    // with: Rhino is MPL-2.0 (file-level copyleft, not on the permissive list) and nanojson's fork names no licence id
    // at all. licenses/components.json carries the texts.
    allowDependency("com.github.TeamNewPipe", "NewPipeExtractor", "v0.26.3") { because("GPL-3.0, LICENSE of TeamNewPipe/NewPipeExtractor at v0.26.3") }
    allowDependency("com.github.TeamNewPipe", "nanojson", "e9d656ddb49a412a5a0a5d5ef20ca7ef09549996") { because("Apache-2.0 (mmastrac/nanojson), the licence of the fork NewPipeExtractor uses") }
    allowDependency("org.mozilla", "rhino", "1.8.1") { because("MPL-2.0, LICENSE of mozilla/rhino") }
    allowDependency("org.mozilla", "rhino-engine", "1.8.1") { because("MPL-2.0, LICENSE of mozilla/rhino") }
    // jsoup's POM names its licence by URL only (https://jsoup.org/license), which licensee cannot map to an SPDX id;
    // jsr305 is named the same long way round. Both are permissive and listed with their real licence in
    // licenses/components.json.
    allowDependency("org.jsoup", "jsoup", "1.22.2") { because("MIT, LICENSE of jhy/jsoup at 1.22.2") }
    allowDependency("com.google.code.findbugs", "jsr305", "3.0.2") { because("Apache-2.0, POM of com.google.code.findbugs:jsr305") }
    // SLF4J (brought along by Ktor's OkHttp engine): MIT, but its POM names the licence by URL only.
    allowDependency("org.slf4j", "slf4j-api", "2.0.19") { because("MIT, LICENSE.md of qos.ch/slf4j at v2.0.19") }
    listOf("material-color-utilities", "material-color-utilities-android").forEach {
        allowDependency("com.materialkolor", it, "5.0.1") { because("Apache-2.0 (Google's Material Color Utilities), MaterialKolor README at tag 5.0.1") }
    }
    // the report is not bundled: the APK's notices come from licenses/ (see NoticesTask below), which uses the report
    bundleAndroidAsset.set(false)
}

/**
 * Writes the APK's one third-party notices file, `assets/licenses/NOTICES.txt`, and the index the in-app licences page
 * reads, `assets/licenses/index.json`, from `licenses/components.json`, the texts in `licenses/texts` and the licensee
 * report of the variant. The build fails when a library of the APK, a font, an image, a raw file or an asset has no
 * entry, when an entry does not list a licence its library declares, or when a text file is missing, so the notices
 * stay complete when something is added (docs/LICENCES-AUDIT.md).
 */
abstract class NoticesTask : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val components: RegularFileProperty

    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val texts: DirectoryProperty

    @get:InputFile @get:PathSensitive(PathSensitivity.NONE)
    abstract val report: RegularFileProperty

    /** Every file of the APK that does not come from a library: fonts, raw files, pictures, assets. */
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val shipped: ConfigurableFileCollection

    @get:Internal
    abstract val moduleDir: DirectoryProperty

    @get:Input
    abstract val variantName: Property<String>

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @Suppress("UNCHECKED_CAST")
    @TaskAction
    fun generate() {
        val base = moduleDir.get().asFile
        val textDir = texts.get().asFile
        val slurper = groovy.json.JsonSlurper()
        val spec = slurper.parse(components.get().asFile) as Map<String, Any?>
        val comps = spec["components"] as List<Map<String, Any?>>
        val shared = spec["sharedTexts"] as Map<String, String>
        val own = ((spec["own"] as Map<String, Any?>)["files"] as List<String>).toSet()
        fun strs(m: Map<String, Any?>, key: String): List<String> = (m[key] as List<*>?).orEmpty().map { it.toString() }
        fun str(m: Map<String, Any?>, key: String): String? = m[key]?.toString()
        fun glob(p: String): Regex = Regex(p.split('*').joinToString(".*") { Regex.escape(it) })
        fun read(name: String): String = File(textDir, name).readText().replace("\r\n", "\n").trimEnd() + "\n"
        val problems = ArrayList<String>()

        // 1. every library in the APK has an entry that lists each licence it declares
        val libraries = slurper.parse(report.get().asFile) as List<Map<String, Any?>>
        val libsOf = comps.associate { str(it, "id")!! to ArrayList<String>() }
        for (lib in libraries) {
            val coord = "${lib["groupId"]}:${lib["artifactId"]}"
            val matching = comps.filter { c -> strs(c, "maven").any { glob(it).matches(coord) } && strs(c, "mavenExclude").none { glob(it).matches(coord) } }
            if (matching.isEmpty()) {
                problems += "$coord:${lib["version"]} is in the APK but has no entry in licenses/components.json"
                continue
            }
            val listed = matching.flatMap { strs(it, "licences") }.toSet()
            val pomNames = matching.flatMap { strs(it, "pomLicences") }.toSet()
            (lib["spdxLicenses"] as List<Map<String, Any?>>?).orEmpty().map { it["identifier"].toString() }
                .filter { it !in listed }.forEach { problems += "$coord declares $it, which its entry does not list" }
            (lib["unknownLicenses"] as List<Map<String, Any?>>?).orEmpty().map { it["name"].toString() }
                .filter { it !in pomNames }.forEach { problems += "$coord declares the licence \"$it\": check its real licence and list it" }
            matching.forEach { libsOf.getValue(str(it, "id")!!) += "$coord:${lib["version"]}" }
        }
        // 2. every other shipped file has an entry (or is the owner's own), and every listed file exists
        val listedFiles = comps.flatMap { strs(it, "files") }.toSet() + own
        shipped.files.map { it.relativeTo(base).invariantSeparatorsPath }.filter { it !in listedFiles }
            .forEach { problems += "$it is in the APK but has no entry (a component's \"files\", or \"own\")" }
        (listedFiles + comps.flatMap { strs(it, "code") }).filter { !File(base, it).exists() }
            .forEach { problems += "$it is named in licenses/components.json but does not exist" }
        // 3. every text exists, every component says under which licence it is
        for (c in comps) {
            (strs(c, "include") + strs(c, "shared")).filter { !File(textDir, it).isFile }
                .forEach { problems += "${str(c, "id")}: licenses/texts/$it is missing" }
            strs(c, "shared").filter { it !in shared }.forEach { problems += "${str(c, "id")}: $it is not in sharedTexts" }
            if (strs(c, "licences").isEmpty() || strs(c, "include").isEmpty() && strs(c, "shared").isEmpty()) {
                problems += "${str(c, "id")}: needs \"licences\" and at least one text"
            }
        }
        if (problems.isNotEmpty()) throw GradleException("Third-party notices are incomplete:\n - " + problems.joinToString("\n - "))

        // 4. write NOTICES.txt (component sections, then each shared licence text once) and its index
        val kept = comps.filter { strs(it, "maven").isEmpty() || libsOf.getValue(str(it, "id")!!).isNotEmpty() }
        val out = StringBuilder()
        val rule = "-".repeat(78) + "\n"
        out.append("Nocturne - third-party notices\n").append("=".repeat(29)).append("\n\n")
        out.append("Nocturne is a fork of Auvalys by DAPZ.DEV, released under GPL-3.0. It contains the open-source components listed below.\n")
        out.append("Each component stays under its own licence; the copyright lines, notices and licence texts that\n")
        out.append("these licences ask to be passed on are reproduced in full in this file.\n")
        out.append("Built for the ${variantName.get()} variant from app/licenses/components.json.\n\n")
        val sections = ArrayList<Map<String, Any?>>()
        for (c in kept) {
            val id = str(c, "id")!!
            val start = out.length
            out.append(rule).append(str(c, "name")).append("\n").append(rule)
            val licences = str(c, "licenceLabel") ?: strs(c, "licences").joinToString(", ")
            out.append("Licence: ").append(licences).append("\n")
            str(c, "use")?.let { out.append("Used for: ").append(it).append("\n") }
            str(c, "url")?.let { out.append("Project: ").append(it).append("\n") }
            str(c, "version")?.let { out.append("Version: ").append(it).append("\n") }
            strs(c, "copyright").forEach { out.append(it).append("\n") }
            val libs = libsOf.getValue(id)
            if (libs.isNotEmpty()) {
                out.append("Libraries in this app (").append(libs.size).append("):\n")
                libs.forEach { out.append("  ").append(it).append("\n") }
            }
            str(c, "note")?.let { out.append("Note: ").append(it).append("\n") }
            for (t in strs(c, "include")) out.append("\n").append(read(t))
            val sharedNames = strs(c, "shared").map { shared.getValue(it) }
            if (sharedNames.isNotEmpty()) out.append("\nFull licence text: ").append(sharedNames.joinToString(" and ")).append(", under \"Licence texts\" at the end of this file.\n")
            out.append("\n")
            val detail = str(c, "version") ?: if (libs.size == 1) libs.first().substringAfterLast(':') else "${libs.size}"
            sections += mapOf("id" to id, "name" to str(c, "name"), "group" to str(c, "group"), "licence" to licences, "detail" to detail, "libraries" to libs.size, "start" to start, "end" to out.length, "shared" to strs(c, "shared"))
        }
        out.append("=".repeat(78)).append("\nLicence texts\n").append("=".repeat(78)).append("\n\n")
        val textRanges = LinkedHashMap<String, Map<String, Any?>>()
        for (t in kept.flatMap { strs(it, "shared") }.distinct()) {
            val start = out.length
            out.append(rule).append(shared.getValue(t)).append("\n").append(rule).append("\n").append(read(t)).append("\n")
            textRanges[t] = mapOf("title" to shared.getValue(t), "start" to start, "end" to out.length)
        }
        out.append(rule).append("Trademarks\n").append(rule).append(str(spec, "trademarks")).append("\n")
        val dir = outputDir.get().asFile.resolve("licenses").apply { deleteRecursively(); mkdirs() }
        dir.resolve("NOTICES.txt").writeText(out.toString(), Charsets.UTF_8)
        val index = mapOf("variant" to variantName.get(), "components" to sections, "texts" to textRanges)
        dir.resolve("index.json").writeText(groovy.json.JsonOutput.toJson(index), Charsets.UTF_8)
        logger.lifecycle("Third-party notices: ${kept.size} components, ${libraries.size} libraries, ${out.length} characters")
    }
}

androidComponents {
    onVariants { variant ->
        // each beta gets its own version code above the release's
        if (variant.buildType == "preview") variant.outputs.forEach { it.versionCode.set(500 + nocturneBeta) }
        val cap = variant.name.replaceFirstChar { it.uppercase() }
        val notices =
            tasks.register<NoticesTask>("generate${cap}Notices") {
                components.set(layout.projectDirectory.file("licenses/components.json"))
                texts.set(layout.projectDirectory.dir("licenses/texts"))
                // the licensee task of the variant checks the licences first, then this task reads its report
                dependsOn("licenseeAndroid$cap")
                report.set(layout.buildDirectory.file("reports/licensee/android$cap/artifacts.json"))
                shipped.from(
                    fileTree("src/main/res") { include("font*/**", "raw*/**", "drawable*/*.png", "drawable*/*.jpg", "drawable*/*.webp", "drawable*/*.gif", "mipmap*/*.png", "mipmap*/*.webp") },
                    fileTree("src/main/assets"),
                )
                moduleDir.set(layout.projectDirectory)
                variantName.set(variant.name)
                outputDir.set(layout.buildDirectory.dir("generated/notices/${variant.name}"))
            }
        variant.sources.assets?.addGeneratedSourceDirectory(notices, NoticesTask::outputDir)
    }
}

// The release key (2 Dec 2026, owner's choice): a PKCS12 keystore OUTSIDE the repo, its path, alias and password from
// ~/.gradle/gradle.properties (nocturneReleaseStoreFile / nocturneReleaseKeyAlias / nocturneReleaseStorePassword). Never in
// git. Without them the release build is not signed.
// Losing this key means the released app can never be updated again: keep its backup.
val releaseStoreFile: File? =
    (findProperty("nocturneReleaseStoreFile") as String?)?.trim()?.takeIf { it.isNotEmpty() }?.let { file(it) }?.takeIf { it.isFile }

android {
    namespace = "com.nocturne.music"
    compileSdk = 37

    signingConfigs {
        if (releaseStoreFile != null) {
            create("release") {
                storeFile = releaseStoreFile
                storeType = "pkcs12"
                keyAlias = (findProperty("nocturneReleaseKeyAlias") as String?)?.trim().orEmpty()
                storePassword = (findProperty("nocturneReleaseStorePassword") as String?)?.trim().orEmpty()
                keyPassword = storePassword
            }
        }
    }

    defaultConfig {
        applicationId = "com.nocturne.music"
        minSdk = 26
        targetSdk = 36
        // the old Auralys ended at 463; the rewrite starts above it (it has had its own id since the first rename; com.nocturne.music since the rename to Nocturne)
        // Continues the Nocturne version line so a release build can update over Nocturne 1.14.0 (48):
        // this fork starts its own lineage but must stay above the version it replaces.
        versionCode = 55
        versionName = "1.21.0"

        // One ABI only: every device this app targets is 64-bit (Play has required a 64-bit build since 2019), and the
        // bundled ONNX Runtime is the single biggest thing in the APK, measured on Build 20: libonnxruntime.so was
        // 12.3 MB compressed for arm64-v8a and 11.1 MB for armeabi-v7a. Shipping the 32-bit copy bought nothing and
        // cost a fifth of the download. A 32-bit-only phone can no longer install this build.
        ndk { abiFilters += listOf("arm64-v8a") }
    }

    buildTypes {
        debug {
            // test builds are debug-signed: their own id, so they never collide with a release-signed install
            applicationIdSuffix = ".preview"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release")
        }
        // the beta (shown as "5.0.0-beta.<n>"): as fast as release (R8, not debuggable) for real-feel testing. It keeps
        // its own id (.preview) so it never collides with a release-signed install, but it must use a *stable* key: the
        // debug key is generated per machine/CI runner, and a new random key makes the APK impossible to install over the
        // previous beta. So when the release keystore is configured we sign the beta with it as well, and only fall back
        // to the debug key for local machines without the keystore.
        create("preview") {
            initWith(getByName("release"))
            applicationIdSuffix = ".preview"
            versionNameSuffix = "-beta.$nocturneBeta"
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources.excludes += setOf("/META-INF/{AL2.0,LGPL2.1}", "/META-INF/versions/9/OSGI-INF/MANIFEST.MF")
        // the two Kuromoji jars (lyrics romanization) carry the same project files
        resources.pickFirsts += setOf("META-INF/CONTRIBUTORS.md", "META-INF/LICENSE.md", "META-INF/NOTICE.md")
        jniLibs {
            // ONNX Runtime (poster cut-out) ships for arm phones only: arm64-v8a and armeabi-v7a (DECISIONS.md item 9).
            // For testing on an x86_64 emulator only, `-PcutoutX86=true` keeps its x86_64 libraries (never for a release).
            excludes += setOf("lib/x86/libonnxruntime.so", "lib/x86/libonnxruntime4j_jni.so")
            if (providers.gradleProperty("cutoutX86").orNull != "true") excludes += setOf("lib/x86_64/libonnxruntime.so", "lib/x86_64/libonnxruntime4j_jni.so")
            // keep native libraries compressed in the APK: the inference library is large, the download stays smaller
            useLegacyPackaging = true
        }
    }

    // developer samples of the recap (round b57: the story, the share picture and the Rekap page with sample listening),
    // only in a build made with -PauDevRecap=true
    // (`adb shell am start -n com.nocturne.music.preview/com.nocturne.music.feature.you.RecapSamplesActivity`); a beta or a
    // release never has them
    if ((project.findProperty("auDevRecap") as String?) == "true") {
        sourceSets.getByName("preview") {
            kotlin.srcDir("src/devrecap/kotlin")
            manifest.srcFile("src/devrecap/AndroidManifest.xml")
        }
    }

    androidResources {
        // the packed cut-out model is already dense; storing it uncompressed lets it be read without inflating
        noCompress += "aumn"
        // the app speaks Indonesian (values/) and English only: the libraries' texts in some 80 other languages are
        // left out of resources.arsc, which is stored uncompressed (the libraries' English stays as their default)
        localeFilters += listOf("en", "in")
    }
}

dependencies {
    implementation(project(":engine"))

    // InnerTubeX (GPL-3.0): YouTube stream resolution with player-cipher + PoToken for the web clients, the same mint
    // ReChord uses. Ktor client (Apache-2.0) is its networking layer; it reuses the app's OkHttpClient.
    implementation("com.github.MetrolistGroup.innertubex:innertubex-android:v0.13.2")
    // Video mode's second extractor: NewPipe works the watch page itself and solves YouTube's signature and `n`
    // throttling there, so it still answers when the stream catalogue (InnerTubeX, the engine's Apple clients) has no
    // usable picture for a video. It brings nanojson, jsoup, jsr305, protobuf-javalite, rhino and rhino-engine with it.
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.26.3")
    implementation("io.ktor:ktor-client-core:3.6.0")
    implementation("io.ktor:ktor-client-okhttp:3.6.0")
    implementation("io.ktor:ktor-client-content-negotiation:3.6.0")
    implementation("io.ktor:ktor-serialization-kotlinx-json:3.6.0")

    implementation("androidx.core:core-ktx:1.18.0")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")

    implementation("androidx.compose.ui:ui:1.12.1")
    implementation("androidx.compose.foundation:foundation:1.12.1")
    implementation("androidx.compose.animation:animation:1.12.1")
    implementation("androidx.compose.material3:material3:1.5.0-alpha28")

    implementation("androidx.media3:media3-exoplayer:1.10.1")
    // video mode: an HLS fallback for pictures whose progressive MP4 cannot be sought (segment-based, no sidx math)
    implementation("androidx.media3:media3-exoplayer-hls:1.10.1")
    implementation("androidx.media3:media3-session:1.10.1")
    implementation("androidx.media3:media3-datasource-okhttp:1.10.1")
    // Spotify's own sign-in (login5, client token) and library services speak protobuf (Apache-2.0)
    implementation("com.google.protobuf:protobuf-javalite:4.35.0")
    // lyrics share video: H.264 + AAC MP4 from drawn frames and a clip of the song (Apache-2.0, same version as the player)
    implementation("androidx.media3:media3-transformer:1.10.1")
    implementation("androidx.media3:media3-effect:1.10.1")

    implementation("io.coil-kt.coil3:coil-compose:3.6.3")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.6.3")

    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")
    implementation("androidx.datastore:datastore-preferences:1.2.1")

    // Liquid Glass: Kyant0/backdrop from Maven Central (Apache 2.0), not a copy from any other app
    implementation("io.github.kyant0:backdrop:2.0.1")
    // continuous (squircle) corners from the same author (Apache 2.0); already in the APK through backdrop
    implementation("io.github.kyant0:shapes:1.2.1")
    // the cover colour's swatches (Apache 2.0)
    implementation("androidx.palette:palette:1.0.0")
    // Kustom: the Material scheme generated from the picked seed colour, and the swatch scorer of the cover colour (MIT)
    implementation("com.materialkolor:material-kolor:5.0.1")
    // the Round icon style: Material Icons Rounded (Apache 2.0); R8 keeps only the icons the app names
    implementation("androidx.compose.material:material-icons-extended:1.7.8")

    // lyrics romanization: Japanese readings from the IPADIC dictionary (Kuromoji, Apache 2.0)
    implementation("com.atilika.kuromoji:kuromoji-ipadic:0.9.0")
    // JVM tests of the pure playback and sound logic (test only, not in the app)
    testImplementation("junit:junit:4.13.2")
    // JVM tests of "Pindahkan dari Auralys" read fake old databases with SQLite (Apache 2.0; test only, never in the app)
    testImplementation("org.xerial:sqlite-jdbc:3.41.2.2")
    // PC sync QR scanner: ZXing core (Apache 2.0) on CameraX (Apache 2.0); nothing from Google Play services
    implementation("com.google.zxing:core:3.5.3")
    // Retained dependency pin from the upstream base; runtime account login uses the YouTube WebView.
    // Dependency pruning is separate from removing the upstream service integration.
    implementation("androidx.browser:browser:1.10.0")
    implementation("androidx.camera:camera-camera2:1.7.0")
    implementation("androidx.camera:camera-lifecycle:1.7.0")
    implementation("androidx.camera:camera-compose:1.7.0")
    // Poster cut-out: runs the MODNet portrait matting network (Apache 2.0) on the phone. ONNX Runtime is MIT.
    implementation("com.microsoft.onnxruntime:onnxruntime-android:1.31.1")
}
