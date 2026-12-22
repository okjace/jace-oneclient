plugins {
    java
}

group = "com.jace"
version = "1.0.0"

repositories {
    maven("https://repo.papermc.io/repository/maven-public/")
    mavenCentral()
    maven("https://repo.opencollab.dev/main/")
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:26.3.build.273-stable")
    compileOnly(files("libs/JaceCore-2.0.0.jar"))
    // Bedrock players (Geyser + Floodgate) get forms instead of clickable chat. Only used when Floodgate is on the server.
    compileOnly("org.geysermc.floodgate:api:2.2.4-SNAPSHOT")
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(25))
}

tasks.withType<JavaCompile> {
    options.encoding = "UTF-8"
}

tasks.processResources {
    val props = mapOf("version" to project.version)
    inputs.properties(props)
    filesMatching("plugin.yml") { expand(props) }
}
