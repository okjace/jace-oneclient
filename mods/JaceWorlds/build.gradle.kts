plugins {
    java
}

group = "com.jace"
version = "1.1.0"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://jitpack.io")
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:26.3.build.273-stable")
    // Built next to this folder (Jace's computer), else the copies in ../libs (GitHub).
    for (jar in listOf("JaceCore/build/libs/JaceCore-2.0.0.jar", "JaceTeleport/build/libs/JaceTeleport-1.0.0.jar")) {
        val name = jar.substringAfterLast('/')
        val local = file("../$jar")
        compileOnly(files(if (local.exists()) local else file("../libs/$name")))
    }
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
