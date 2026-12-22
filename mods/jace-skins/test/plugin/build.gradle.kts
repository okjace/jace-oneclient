plugins { java }
repositories {
    maven("https://repo.papermc.io/repository/maven-public/")
    mavenCentral()
}
dependencies {
    compileOnly("io.papermc.paper:paper-api:26.3.build.273-stable")
    compileOnly(files("../../libs/JaceCore-2.0.0.jar"))
    compileOnly(files("../../build/libs/JaceSkins-1.0.0.jar"))
}
java { toolchain.languageVersion.set(JavaLanguageVersion.of(25)) }
