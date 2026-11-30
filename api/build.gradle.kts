plugins {
    `java-library`
}

dependencies {
    api(platform(libs.aether.bom))
    api(libs.aether.packet)
    compileOnly("io.papermc.paper:paper-api:1.21.4-R0.1-SNAPSHOT")
    compileOnly(libs.packetevents.spigot)

    testImplementation("io.papermc.paper:paper-api:1.21.4-R0.1-SNAPSHOT")
    testImplementation(libs.packetevents.spigot)
}
