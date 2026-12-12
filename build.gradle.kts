// pets: a pet manager for arbor, built on its public API only. Same compiler rules as
// arbor: --release 21, -Xlint:all -Werror, reproducible jar. No third-party dependencies.
plugins { java }

sourceSets {
    main {
        java.setSrcDirs(listOf("src"))
        resources.setSrcDirs(listOf("resources"))
    }
    test {
        java.setSrcDirs(emptyList<String>())
        resources.setSrcDirs(emptyList<String>())
    }
}

// The vendored pet-core Java client (vendor/pet-core, MIT, unedited) is copied with its package moved to
// dev.danielstephenson.arbor.pets.petcore, because arbor loads every mod jar through one shared class loader.
// It is Java 8 code that predates -Xlint:all -Werror, so it gets its own source set with plain lint.
val petcoreSrc = layout.buildDirectory.dir("petcore-src")
val relocatePetcore by tasks.registering(Copy::class) {
    from("vendor/pet-core/src")
    into(petcoreSrc)
    filter { it.replace("preponderous.petcore", "dev.danielstephenson.arbor.pets.petcore") }
}
sourceSets {
    create("petcore") { java.setSrcDirs(listOf(petcoreSrc)) }
}
tasks.named<JavaCompile>("compilePetcoreJava") {
    dependsOn(relocatePetcore)
    options.release.set(21)
    options.encoding = "UTF-8"
}
sourceSets.main { compileClasspath += sourceSets["petcore"].output }
tasks.named("compileJava") { dependsOn("compilePetcoreJava") }

// Substituted by the included arbor build (settings.gradle.kts).
dependencies { compileOnly("dev.danielstephenson.arbor:api") }

tasks.named<JavaCompile>("compileJava") {
    options.release.set(21)
    options.encoding = "UTF-8"
    options.compilerArgs.addAll(listOf("-Xlint:all", "-Werror"))
}

tasks.jar {
    archiveFileName.set("pets.jar")
    isPreserveFileTimestamps = false
    isReproducibleFileOrder = true
    from(sourceSets["petcore"].output)
}
