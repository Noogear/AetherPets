plugins {
    `java-library`
}

dependencies {
    api(platform(libs.aether.bom))
    api(libs.aether.packet)
    api(libs.aether.item)
    api(libs.aether.hook)
    compileOnly(libs.paper.api)
    compileOnly(libs.packetevents.spigot)

    testImplementation(libs.paper.api)
    testImplementation(libs.packetevents.spigot)
}
