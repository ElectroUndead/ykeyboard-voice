import org.jetbrains.kotlin.gradle.dsl.JvmTarget

group = "dev.electroundead.ykeyboardvoice"

patches {
    about {
        name = "YKeyboard Voice"
        description = "Morphe patches for Yandex Keyboard (ru.yandex.androidkeyboard): offline TinyASR voice input, signature spoof, privacy and promo cleanup. Based on the Nyandex skeleton (GPL-3.0)."
        source = "git@github.com:ElectroUndead/ykeyboard-voice.git"
        author = "ElectroUndead"
        contact = "https://github.com/ElectroUndead/ykeyboard-voice/issues"
        website = "https://github.com/ElectroUndead/ykeyboard-voice"
        license = "GPLv3"
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// Separate configuration so gson is available at runtime for the
// generatePatchesList task but never bundled into the APK.
val patchListGeneratorClasspath = configurations.create("patchListGeneratorClasspath")

dependencies {
    compileOnly(libs.gson)
    patchListGeneratorClasspath(libs.gson)

    // Morphe's universal signature spoof, used by spoofAppSignaturePatch.
    implementation(libs.morphe.patches.library)

    testImplementation(kotlin("test"))
    testImplementation(libs.kotlinx.coroutines.core)
    testImplementation(libs.org.json)
    testRuntimeOnly(libs.junit.jupiter.engine)
}

tasks {
    test {
        useJUnitPlatform()
        // The integration tests need a stock APK and are skipped otherwise:
        // YM_APK=/path/to/base.apk ./gradlew :patches:test
    }

    register<JavaExec>("generatePatchesList") {
        description = "Build patch with patch list"

        dependsOn(build)

        classpath = sourceSets["main"].runtimeClasspath + patchListGeneratorClasspath
        mainClass.set("util.PatchListGeneratorKt")
    }

    // Used by gradle-semantic-release-plugin.
    publish {
        dependsOn("generatePatchesList")
    }
}
