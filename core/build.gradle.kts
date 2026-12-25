import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins { id("org.jetbrains.kotlin.jvm") }

java { sourceCompatibility = JavaVersion.VERSION_1_8; targetCompatibility = JavaVersion.VERSION_1_8 }
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_1_8); freeCompilerArgs.add("-Xjdk-release=1.8") } }

dependencies {
    compileOnly("org.json:json:20240303") // Android has this built in
    testImplementation("org.json:json:20240303")
    testImplementation("junit:junit:4.13.2")
}
