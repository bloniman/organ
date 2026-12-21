plugins {
    java
    id("io.papermc.paperweight.userdev") version "2.0.0-beta.24"
}
group = "me.minusorgans"
version = "1.0.0"
repositories { maven("https://repo.papermc.io/repository/maven-public/") }
dependencies {
    // Change this to match your server version
    paperweight.paperDevBundle("1.21.11-R0.1-SNAPSHOT")
}
java { toolchain.languageVersion.set(JavaLanguageVersion.of(21)) }

paperweight.reobfArtifactConfiguration = io.papermc.paperweight.userdev.ReobfArtifactConfiguration.MOJANG_PRODUCTION
