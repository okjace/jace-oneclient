plugins { java }
repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}
dependencies {
    compileOnly("io.papermc.paper:paper-api:26.3.build.273-stable")
    compileOnly(files("../../../jace-trolls/libs/JaceCore-2.0.0.jar"))
    compileOnly(files("../../../jace-trolls/libs/JaceWorlds-1.0.0.jar"))
    compileOnly(files("../../build/libs/JaceJustice-1.0.2.jar"))
}
java { toolchain.languageVersion.set(JavaLanguageVersion.of(25)) }
