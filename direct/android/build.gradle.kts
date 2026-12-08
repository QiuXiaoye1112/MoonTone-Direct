plugins {
    id("com.android.application") version "9.4.1"
}

abstract class SharedMoonToneSources : DefaultTask() {
    @get:InputFiles
    abstract val sources: ConfigurableFileCollection

    @get:OutputDirectory
    abstract val output: DirectoryProperty

    @TaskAction
    fun copySources() {
        val destination = output.get().asFile
        sources.forEach { it.copyTo(destination.resolve(it.name), overwrite = true) }
    }
}

val originalApp = file("../../echolink-app/app/src/main")
val sharedSources = tasks.register<SharedMoonToneSources>("sharedMoonToneSources") {
    sources.from(fileTree(originalApp.resolve("java")) {
        include("**/StereoDriftBuffer.kt", "**/PcmProtocol.kt", "**/PlaybackBufferTuner.kt", "**/MoonToneLog.kt")
    })
    output.set(layout.buildDirectory.dir("generated/sharedMoonTone"))
}

android {
    namespace = "com.halo.moontone.direct"
    compileSdk = 37
    ndkVersion = "27.3.13750724"
    defaultConfig {
        applicationId = "com.halo.moontone.direct"
        minSdk = 29
        targetSdk = 37
        versionCode = 8
        versionName = "0.4.5"
        ndk { abiFilters += listOf("arm64-v8a", "x86_64") }
    }
    externalNativeBuild { ndkBuild { path = file("src/main/jni/Android.mk") } }
    sourceSets["main"].assets.directories.add(originalApp.resolve("assets").path)
}

androidComponents.onVariants { variant ->
    variant.sources.kotlin?.addGeneratedSourceDirectory(sharedSources, SharedMoonToneSources::output)
}

dependencies {
    testImplementation("junit:junit:4.13.2")
}
