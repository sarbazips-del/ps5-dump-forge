import com.android.build.api.dsl.ApplicationExtension
import org.gradle.api.DefaultTask
import org.gradle.api.Plugin
import org.gradle.api.Project
import org.gradle.kotlin.dsl.configure
import org.gradle.kotlin.dsl.get

const val TASK_GROUP = "rust"
open class Config { lateinit var rootDirRel: String }

open class RustPlugin : Plugin<Project> {
    private lateinit var config: Config
    override fun apply(project: Project) = with(project) {
        config = extensions.create("rust", Config::class.java)
        val defaultAbiList = listOf("arm64-v8a")
        val abiList = (findProperty("abiList") as? String)?.split(',') ?: defaultAbiList
        val defaultArchList = listOf("arm64")
        val archList = (findProperty("archList") as? String)?.split(',') ?: defaultArchList
        val targetsList = (findProperty("targetList") as? String)?.split(',') ?: listOf("aarch64")
        require(abiList.all { it == "arm64-v8a" } && archList.all { it == "arm64" } && targetsList.all { it == "aarch64" }) { "this Android project only supports ARM64" }
        extensions.configure<ApplicationExtension> {
            flavorDimensions.add("abi")
            productFlavors {
                create("universal") { dimension = "abi"; ndk { abiFilters += abiList } }
                defaultArchList.forEachIndexed { index, arch ->
                    create(arch) { dimension = "abi"; ndk { abiFilters.add(defaultAbiList[index]) } }
                }
            }
        }
        afterEvaluate {
            for (profile in listOf("debug", "release")) {
                val capitalized = profile.replaceFirstChar { it.uppercase() }
                val buildTask = tasks.maybeCreate("rustBuildUniversal$capitalized", DefaultTask::class.java).apply { group = TASK_GROUP; description = "Build dynamic library in $profile mode for all targets" }
                tasks["mergeUniversal${capitalized}JniLibFolders"].dependsOn(buildTask)
                for (targetPair in targetsList.withIndex()) {
                    val targetName = targetPair.value
                    val targetArch = archList[targetPair.index]
                    val targetCapitalized = targetArch.replaceFirstChar { it.uppercase() }
                    val targetBuildTask = project.tasks.register("rustBuild$targetCapitalized$capitalized", BuildTask::class.java) {
                        group = TASK_GROUP
                        description = "Build dynamic library in $profile mode for $targetArch"
                        rootDirRel = config.rootDirRel
                        projectDir = project.projectDir.path
                        target = targetName
                        release = profile == "release"
                    }
                    buildTask.dependsOn(targetBuildTask)
                    tasks["merge$targetCapitalized${capitalized}JniLibFolders"].dependsOn(targetBuildTask)
                }
            }
        }
    }
}
