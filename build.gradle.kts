plugins {
    `java-library`
}

group = property("group") as String
version = property("version") as String

// Default target is Paper 26.1.2. Build for the 26.2 line with
//   ./gradlew build -PpaperApi=26.2.build.135-stable -PapiVersion=26.2
val defaultApiVersion = "26.1"
val paperApi = providers.gradleProperty("paperApi").getOrElse("26.1.2.build.74-stable")
val apiVersion = providers.gradleProperty("apiVersion").getOrElse(defaultApiVersion)
val javaVersion = providers.gradleProperty("javaVersion").getOrElse("25").toInt()

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/") { name = "papermc" }
    maven("https://jitpack.io") {
        name = "jitpack"
        content { includeGroup("com.github.MilkBowl") }
    }
}

configurations.testImplementation {
    extendsFrom(configurations.compileOnly.get())
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:$paperApi")
    // The Vault economy interface this plugin implements (provided at runtime by the Vault plugin).
    compileOnly("com.github.MilkBowl:VaultAPI:1.7.1")
    // Loaded at runtime by GeoEconomyPluginLoader via Paper's library loader (keep versions in sync).
    compileOnly("org.xerial:sqlite-jdbc:3.53.4.0")

    testImplementation(platform("org.junit:junit-bom:6.1.3"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java {
    toolchain { languageVersion.set(JavaLanguageVersion.of(javaVersion)) }
    withSourcesJar()
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(javaVersion)
    options.compilerArgs.add("-Xlint:all,-processing")
}

tasks.processResources {
    val props = mapOf("version" to project.version, "apiVersion" to apiVersion)
    inputs.properties(props)
    filesMatching("paper-plugin.yml") { expand(props) }
}

tasks.test {
    useJUnitPlatform()
    testLogging { events("passed", "skipped", "failed") }
}

tasks.jar {
    archiveBaseName.set("GeoEconomy")
    if (apiVersion != defaultApiVersion) {
        archiveClassifier.set("paper-$apiVersion")
    }
}
