plugins {
    id("com.gradleup.shadow")
}

dependencies {
    implementation(project(":api"))

    implementation(platform("com.aether:aether-bom:1.0.0-SNAPSHOT"))
    implementation("com.aether:aether-config-core")
    implementation("com.aether:aether-config-yaml")
    implementation("com.aether:aether-config-paper")
    implementation("com.aether:aether-common")
    implementation("com.aether:aether-runtime")
    implementation("com.aether:aether-database")
    implementation("com.aether:aether-packet")
    implementation("com.aether:aether-hook")
    implementation("com.aether:aether-command")
    implementation("com.aether:aether-gui")

    compileOnly("io.papermc.paper:paper-api:1.21.4-R0.1-SNAPSHOT")
    compileOnly("com.github.retrooper:packetevents-spigot:2.14.0")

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
    relocate("com.zaxxer.hikari", "com.aether.pets.libs.hikari")
    relocate("net.momirealms.sparrow.ui", "com.aether.pets.libs.sparrow.ui")
    listOf("config", "common", "runtime", "database", "packet", "hook", "command", "gui").forEach { pkg ->
        relocate("com.aether.$pkg", "com.aether.pets.libs.aether.$pkg")
    }
}

tasks.named("assemble") {
    dependsOn(tasks.named("shadowJar"))
}
