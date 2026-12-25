plugins {
	id("java")
}

dependencies {
	implementation(project(":platform"))

	// Vanilla 26.4.1 dependency set, generated from the official
	// launcher version JSON (piston-meta.mojang.com, pinned by SHA-1 in the workflow)
	implementation("at.yawk.lz4:lz4-java:1.12.1-mojang")
	implementation("com.azure:azure-json:1.4.0")
	implementation("com.github.oshi:oshi-common:7.7.2")
	implementation("com.github.oshi:oshi-core-ffm:7.7.2")
	implementation("com.google.code.gson:gson:2.15.0")
	implementation("com.google.guava:failureaccess:1.0.3")
	implementation("com.google.guava:guava:33.8.0-jre")
	implementation("com.ibm.icu:icu4j:78.3")
	implementation("com.microsoft.azure:msal4j:1.24.1")
	implementation("com.mojang:authlib:13.0.85")
	implementation("com.mojang:blocklist:1.0.10")
	implementation("com.mojang:brigadier:1.3.11")
	implementation("com.mojang:datafixerupper:11.0.22")
	implementation("com.mojang:jtracy:1.14.42")
	implementation("com.mojang:logging:1.7.12")
	implementation("com.mojang:patchy:2.2.10")
	implementation("com.mojang:text2speech:1.19.12")
	implementation("commons-codec:commons-codec:1.23.0")
	implementation("commons-io:commons-io:2.22.0")
	implementation("io.netty:netty-buffer:4.2.19.Final")
	implementation("io.netty:netty-codec-base:4.2.19.Final")
	implementation("io.netty:netty-codec-compression:4.2.19.Final")
	implementation("io.netty:netty-codec-http:4.2.19.Final")
	implementation("io.netty:netty-common:4.2.19.Final")
	implementation("io.netty:netty-handler:4.2.19.Final")
	implementation("io.netty:netty-resolver:4.2.19.Final")
	implementation("io.netty:netty-transport-classes-epoll:4.2.19.Final")
	implementation("io.netty:netty-transport-classes-kqueue:4.2.19.Final")
	implementation("io.netty:netty-transport-native-epoll:4.2.19.Final:linux-x86_64")
	implementation("io.netty:netty-transport-native-unix-common:4.2.19.Final")
	implementation("io.netty:netty-transport:4.2.19.Final")
	implementation("it.unimi.dsi:fastutil:8.5.19")
	implementation("net.java.dev.jna:jna-platform:5.19.1-mojang")
	implementation("net.java.dev.jna:jna:5.19.1-mojang")
	implementation("net.sf.jopt-simple:jopt-simple:5.0.4")
	implementation("org.apache.commons:commons-compress:1.28.0")
	implementation("org.apache.commons:commons-lang3:3.22.0")
	implementation("org.apache.logging.log4j:log4j-api:2.26.0")
	implementation("org.apache.logging.log4j:log4j-core:2.26.0")
	implementation("org.apache.logging.log4j:log4j-slf4j2-impl:2.26.0")
	implementation("org.jcraft:jorbis:0.0.17")
	implementation("org.joml:joml:1.10.9")
	implementation("org.jspecify:jspecify:1.0.1")
	implementation("org.lwjgl:lwjgl-freetype:3.4.3-mojang-2.15.0")
	implementation("org.lwjgl:lwjgl-jemalloc:3.4.3-mojang")
	implementation("org.lwjgl:lwjgl-openal:3.4.3-mojang")
	implementation("org.lwjgl:lwjgl-opengl:3.4.3-mojang")
	implementation("org.lwjgl:lwjgl-sdl:3.4.3-mojang")
	implementation("org.lwjgl:lwjgl-shaderc:3.4.3-mojang")
	implementation("org.lwjgl:lwjgl-spvc:3.4.3-mojang")
	implementation("org.lwjgl:lwjgl-stb:3.4.3-mojang")
	implementation("org.lwjgl:lwjgl-vma:3.4.3-mojang")
	implementation("org.lwjgl:lwjgl-vulkan:3.4.3-mojang")
	implementation("org.lwjgl:lwjgl:3.4.3-mojang")
	implementation("org.slf4j:slf4j-api:2.0.20")
	// VBV ViaVersion: per-server protocol translation (client-side; see com.melonman106.vbvclient.via).
	implementation("com.viaversion:viaversion-common:5.13.2")

	// Compile-time only: referenced by decompiled sources, not shipped at runtime
	compileOnly("org.jetbrains:annotations:26.0.2")
	compileOnly("org.teavm:teavm-interop:0.13.1")
	compileOnly("org.teavm:teavm-jso:0.13.1")
	compileOnly("org.teavm:teavm-jso-apis:0.13.1")
	compileOnly("ca.weblite:java-objc-bridge:1.1")

	// Native libraries for the Linux build host
	runtimeOnly("com.mojang:jtracy:1.14.42:natives-linux")
	runtimeOnly("org.lwjgl:lwjgl-freetype:3.4.3-mojang-2.15.0:natives-linux")
	runtimeOnly("org.lwjgl:lwjgl-jemalloc:3.4.3-mojang:natives-linux")
	runtimeOnly("org.lwjgl:lwjgl-openal:3.4.3-mojang:natives-linux")
	runtimeOnly("org.lwjgl:lwjgl-opengl:3.4.3-mojang:natives-linux")
	runtimeOnly("org.lwjgl:lwjgl-sdl:3.4.3-mojang:natives-linux")
	runtimeOnly("org.lwjgl:lwjgl-shaderc:3.4.3-mojang:natives-linux")
	runtimeOnly("org.lwjgl:lwjgl-spvc:3.4.3-mojang:natives-linux")
	runtimeOnly("org.lwjgl:lwjgl-stb:3.4.3-mojang:natives-linux")
	runtimeOnly("org.lwjgl:lwjgl-vma:3.4.3-mojang:natives-linux")
	runtimeOnly("org.lwjgl:lwjgl:3.4.3-mojang:natives-linux")
}

tasks.register<JavaExec>("eaglerServerPausePolicyTest") {
	group = "verification"
	description = "Checks LAN pause exemption and paused worldgen scheduling."
	classpath = sourceSets["test"].runtimeClasspath
	mainClass.set("net.lax1dude.eaglercraft.v1_8.sp.server.EaglerServerPausePolicyTest")
}

val webSocketPacketBridgePolicyTestClasses = tasks.register<JavaCompile>("webSocketPacketBridgePolicyTestClasses") {
	group = "verification"
	description = "Compiles the isolated WebSocket packet bridge policy check."
	source = fileTree("src/test/java") {
		include("net/lax1dude/eaglercraft/v1_8/socket/WebSocketPacketBridgePolicyTest.java")
	}
	classpath = sourceSets["main"].runtimeClasspath
	destinationDirectory.set(layout.buildDirectory.dir("websocket-packet-bridge-policy-test"))
}

tasks.register<JavaExec>("webSocketPacketBridgePolicyTest") {
	group = "verification"
	description = "Checks direct-Eagler packet compatibility and relay retry policy."
	dependsOn(webSocketPacketBridgePolicyTestClasses)
	classpath = files(webSocketPacketBridgePolicyTestClasses.flatMap { it.destinationDirectory }) + sourceSets["main"].runtimeClasspath
	mainClass.set("net.lax1dude.eaglercraft.v1_8.socket.WebSocketPacketBridgePolicyTest")
}
