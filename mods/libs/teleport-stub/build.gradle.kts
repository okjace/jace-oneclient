// Only for building Jace Worlds on GitHub, where Jace Teleport's code isn't. Not a real plugin.
plugins { java }
version = "1.0.0"
repositories { mavenCentral(); maven("https://repo.papermc.io/repository/maven-public/") }
dependencies { compileOnly("io.papermc.paper:paper-api:26.3.build.273-stable") }
java { toolchain.languageVersion.set(JavaLanguageVersion.of(25)) }
