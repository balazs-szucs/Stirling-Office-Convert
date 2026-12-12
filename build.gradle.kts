import com.github.jk1.license.render.JsonReportRenderer
import stirling.software.gradle.DeclaredLicenseFilter
import stirling.software.gradle.ModuleLicenseOverrideFilter

plugins {
    id("com.github.jk1.dependency-license-report")
}

allprojects {
    group = "com.stirling"
    version = findProperty("officeconvert.version")?.toString() ?: "0.1.0-SNAPSHOT"

    repositories {
        mavenCentral()
    }
}

val vulnerableFloors = listOf(libs.log4j.api)

subprojects {
    apply(plugin = "java")

    extensions.configure<JavaPluginExtension> {
        withSourcesJar()
        toolchain {
            languageVersion.set(JavaLanguageVersion.of(25))
        }
    }

    // floors for vulnerable transitive versions (POI -> log4j-api)
    dependencies {
        constraints {
            vulnerableFloors.forEach { "implementation"(it) }
        }
    }

    tasks.withType<JavaCompile>().configureEach {
        options.release.set(25)
        options.encoding = "UTF-8"
        options.compilerArgs.addAll(listOf("-Xlint:all,-serial,-processing", "-Werror", "-g:source,lines"))
    }

    tasks.withType<AbstractArchiveTask>().configureEach {
        isPreserveFileTimestamps = false
        isReproducibleFileOrder = true
    }

    tasks.withType<Test>().configureEach {
        useJUnitPlatform()
        maxHeapSize = "1g"
        testLogging {
            events("failed")
            exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
        }
    }

    plugins.withId("maven-publish") {
        apply(plugin = "signing")
        extensions.configure<JavaPluginExtension> {
            withJavadocJar()
        }
        tasks.withType<Javadoc>().configureEach {
            (options as StandardJavadocDocletOptions).apply {
                addStringOption("Xdoclint:none", "-quiet")
                encoding = "UTF-8"
                charSet = "UTF-8"
            }
        }
        val publishing = extensions.getByType<PublishingExtension>()
        publishing.publications.create<MavenPublication>("mavenJava") {
            from(components["java"])
            pom {
                url.set("https://github.com/Stirling-Tools/Stirling-Office-Convert")
                licenses {
                    license {
                        name.set("MIT License")
                        url.set("https://opensource.org/licenses/MIT")
                    }
                }
                developers {
                    developer {
                        id.set("stirling-tools")
                        name.set("Stirling Tools")
                        url.set("https://github.com/Stirling-Tools")
                    }
                }
                scm {
                    connection.set("scm:git:git://github.com/Stirling-Tools/Stirling-Office-Convert.git")
                    developerConnection.set("scm:git:ssh://github.com/Stirling-Tools/Stirling-Office-Convert.git")
                    url.set("https://github.com/Stirling-Tools/Stirling-Office-Convert")
                }
            }
        }
        publishing.repositories {
            maven {
                name = "centralPortal"
                val releasesUrl = uri("https://ossrh-staging-api.central.sonatype.com/service/local/staging/deploy/maven2/")
                val snapshotsUrl = uri("https://central.sonatype.com/repository/maven-snapshots/")
                url = if (version.toString().endsWith("SNAPSHOT")) snapshotsUrl else releasesUrl
                credentials {
                    username = findProperty("centralPortalUsername")?.toString()
                        ?: System.getenv("CENTRAL_PORTAL_USERNAME") ?: ""
                    password = findProperty("centralPortalPassword")?.toString()
                        ?: System.getenv("CENTRAL_PORTAL_PASSWORD") ?: ""
                }
            }
            maven {
                name = "r2Staging"
                url = uri(rootProject.layout.buildDirectory.dir("r2-repo"))
            }
            maven {
                name = "githubPackages"
                val targetRepo = findProperty("githubPackagesRepo")?.toString()
                    ?: System.getenv("GITHUB_REPOSITORY")
                    ?: "Stirling-Tools/Stirling-Office-Convert"
                url = uri("https://maven.pkg.github.com/$targetRepo")
                credentials {
                    username = findProperty("githubActor")?.toString() ?: System.getenv("GITHUB_ACTOR") ?: ""
                    password = findProperty("githubToken")?.toString() ?: System.getenv("GITHUB_TOKEN") ?: ""
                }
            }
        }
        val signingKey = findProperty("signing.key")?.toString() ?: System.getenv("GPG_SIGNING_KEY")
        val signingPassword = findProperty("signing.password")?.toString() ?: System.getenv("GPG_SIGNING_PASSWORD")
        if (signingKey != null && signingPassword != null) {
            extensions.configure<SigningExtension> {
                useInMemoryPgpKeys(signingKey, signingPassword)
                sign(publishing.publications["mavenJava"])
            }
        }
    }
}

gradle.taskGraph.whenReady {
    val signedLater = (findProperty("officeconvert.signStagingLater")?.toString() ?: "false").toBoolean()
    val releasing = allTasks.any {
        it.name.contains("ToCentralPortalRepository") || (!signedLater && it.name.contains("ToR2StagingRepository"))
    }
    if (releasing && !version.toString().endsWith("SNAPSHOT")
            && (findProperty("signing.key") ?: System.getenv("GPG_SIGNING_KEY")) == null) {
        throw GradleException("Releases must be signed: set GPG_SIGNING_KEY and GPG_SIGNING_PASSWORD")
    }
}

tasks.register("finalizePortalDeployment") {
    group = "publishing"
    description = "POST to the OSSRH staging API to hand the uploaded deployment to the Central Portal"

    doLast {
        val namespace = project.group.toString()
        val autoRelease = (findProperty("autoRelease")?.toString() ?: "false").toBoolean()
        val publishingType = if (autoRelease) "automatic" else "user_managed"
        val url = "https://ossrh-staging-api.central.sonatype.com/manual/upload/defaultRepository/$namespace" +
            "?publishing_type=$publishingType"

        val user = findProperty("centralPortalUsername")?.toString()
            ?: System.getenv("CENTRAL_PORTAL_USERNAME")
            ?: error("No Central Portal username configured")
        val pass = findProperty("centralPortalPassword")?.toString()
            ?: System.getenv("CENTRAL_PORTAL_PASSWORD")
            ?: error("No Central Portal password configured")
        val bearer = java.util.Base64.getEncoder().encodeToString("$user:$pass".toByteArray())

        val request = java.net.http.HttpRequest.newBuilder()
            .uri(java.net.URI.create(url))
            .header("Authorization", "Bearer $bearer")
            .POST(java.net.http.HttpRequest.BodyPublishers.noBody())
            .build()
        println("Finalizing deployment to Central Portal (publishingType=$publishingType) ...")
        val response = java.net.http.HttpClient.newHttpClient()
            .send(request, java.net.http.HttpResponse.BodyHandlers.ofString())
        if (response.statusCode() !in 200..299) {
            error("Failed to finalize deployment: HTTP ${response.statusCode()}\n${response.body()}")
        }
        println(if (autoRelease) "Finalized; artifacts reach Maven Central after validation (10-30 min)"
                else "Finalized; review and publish at https://central.sonatype.com/publishing/deployments")
    }
}

tasks.register("publishAllToR2Staging") {
    group = "publishing"
    description = "Publish every published module into build/r2-repo for upload to maven.stirlingpdf.com"
    dependsOn(provider {
        subprojects.filter { it.plugins.hasPlugin("maven-publish") }
            .map { "${it.path}:publishAllPublicationsToR2StagingRepository" }
    })
}

tasks.register("publishAllToCentralPortal") {
    group = "publishing"
    description = "Publish every published module to the Central Portal (upload + finalize)"
    dependsOn(provider {
        subprojects.filter { it.plugins.hasPlugin("maven-publish") }
            .map { "${it.path}:publishAllPublicationsToCentralPortalRepository" }
    })
    finalizedBy("finalizePortalDeployment")
}

val moduleLicenseOverridesFile = layout.projectDirectory.file("licenses/license-overrides.json").asFile

licenseReport {
    projects = (listOf(project) + subprojects).toTypedArray()
    renderers = arrayOf(JsonReportRenderer())
    allowedLicensesFile = layout.projectDirectory.file("licenses/allowed-licenses.json").asFile
    outputDir = layout.buildDirectory.dir("reports/dependency-license").get().asFile.path
    configurations = arrayOf("runtimeClasspath")
    filters = arrayOf(DeclaredLicenseFilter(), ModuleLicenseOverrideFilter(moduleLicenseOverridesFile))
}

tasks.named("generateLicenseReport") {
    inputs.file(moduleLicenseOverridesFile)
}

tasks.named("checkLicensePreparation") {
    inputs.file(moduleLicenseOverridesFile)
}

val moduleLayers = mapOf(
    ":core" to 0,
    ":legacy" to 1,
    ":lineart" to 1,
    ":optimize" to 1,
    ":topdf" to 2,
    ":pdfa" to 3,
)
val sidewaysEdges = setOf(":pdfa" to ":topdf")
val facadeModules = setOf(":cli", ":app")

tasks.register("verifyLayering") {
    group = "verification"
    description = "Fail if a module depends on an equal or higher layer (docs/architecture.md)"
    doLast {
        val violations = mutableListOf<String>()
        for (sub in subprojects) {
            val deps = sub.configurations.flatMap { cfg ->
                cfg.dependencies.filterIsInstance<ProjectDependency>().map { it.path }
            }.toSortedSet()
            for (dep in deps) {
                if (dep == sub.path) continue
                val fromLayer = moduleLayers[sub.path]
                val toLayer = moduleLayers[dep]
                when {
                    sub.path in facadeModules -> Unit
                    fromLayer == null ->
                        violations += "${sub.path}: unregistered module; add it to moduleLayers in build.gradle.kts"
                    toLayer == null ->
                        violations += "${sub.path} -> $dep: target is not a registered layer module"
                    (sub.path to dep) in sidewaysEdges -> Unit
                    toLayer >= fromLayer ->
                        violations += "${sub.path} (L$fromLayer) -> $dep (L$toLayer): may only depend on lower layers"
                }
            }
        }
        if (violations.isEmpty()) {
            println("verifyLayering: OK, no layering violations")
        } else {
            violations.forEach { println("  - $it") }
            throw GradleException("verifyLayering: ${violations.size} violation(s); see docs/architecture.md")
        }
    }
}

subprojects {
    tasks.matching { it.name == "check" }.configureEach {
        dependsOn(rootProject.tasks.named("verifyLayering"))
    }
}
