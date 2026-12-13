plugins {
    id("com.aether.library")
}

dependencies {
    compileOnly(libs.aether.runtime)
    api(platform(libs.aether.bom))
    api(libs.aether.math)
    api(libs.aether.packet)
    api(libs.aether.item)
    api(libs.aether.text)
    compileOnly(libs.paper.api)
    compileOnly(libs.packetevents.spigot)

    testImplementation(libs.paper.api)
    testImplementation(libs.packetevents.spigot)
}
