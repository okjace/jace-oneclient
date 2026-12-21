plugins {
    java
}

group = "com.jace"
version = "1.0.1"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    
}

dependencies {
    compileOnly("io.papermc.paper:paper-api:26.3.build.273-stable")
    // The jars in libs/ (on GitHub), or the ones built next to this folder (on Jace's computer).
    for (jar in listOf("JaceCore/build/libs/JaceCore-2.0.0.jar", "JaceWorlds/build/libs/JaceWorlds-1.0.0.jar")) {
        val name = jar.substringAfterLast('/')
        compileOnly(files(if (file("libs/$name").exists()) "libs/$name" else "../$jar"))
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
