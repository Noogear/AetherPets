plugins {
    id("com.gradleup.shadow")
}

dependencies {
    implementation(project(":aetherpets-api"))

    implementation("com.aether:aether-config-core:2.0.0-SNAPSHOT")
    implementation("com.aether:aether-config-yaml:2.0.0-SNAPSHOT")
    implementation("com.aether:aether-config-paper:2.0.0-SNAPSHOT")

    compileOnly("io.papermc.paper:paper-api:1.21.4-R0.1-SNAPSHOT")
    compileOnly("com.github.retrooper:packetevents-spigot:2.14.0")

    implementation("com.zaxxer:HikariCP:6.2.1") {
        exclude(group = "org.slf4j", module = "slf4j-api")
    }

    testImplementation("io.papermc.paper:paper-api:1.21.4-R0.1-SNAPSHOT")
    testImplementation("com.github.retrooper:packetevents-spigot:2.14.0")
    testImplementation("io.netty:netty-buffer:4.1.115.Final")
    testImplementation("org.xerial:sqlite-jdbc:3.47.1.0")
}

tasks.named<ProcessResources>("processResources") {
    filteringCharset = "UTF-8"
    val props = mapOf("version" to project.version.toString())
    inputs.properties(props)
    filesMatching("paper-plugin.yml") {
        expand(props)
    }
}

tasks.named<Jar>("jar") {
    archiveBaseName.set("AetherPets")
    archiveClassifier.set("plain")
}

tasks.named<com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar>("shadowJar") {
    archiveBaseName.set("AetherPets")
    archiveClassifier.set("")
    dependencies {
        exclude(dependency("org.yaml:snakeyaml"))
    }
    relocate("com.zaxxer.hikari", "com.aetherpets.libs.hikari")
    relocate("com.aether.config", "com.aetherpets.libs.config")
}

tasks.named("assemble") {
    dependsOn(tasks.named("shadowJar"))
}
