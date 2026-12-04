package gg.aquatic.testimpact.gradle.internal

import org.gradle.api.services.BuildService
import org.gradle.api.services.BuildServiceParameters
import java.util.concurrent.ConcurrentHashMap

/**
 * Lets one `testImpactBaseline` task per settings directory run in a build: the plugin registers the task in every project
 * that applies it, and a second nested build for the same repository would only wait for the first one's lock.
 */
internal abstract class BaselineRunnerService : BuildService<BuildServiceParameters.None> {
    private val claimed = ConcurrentHashMap<String, String>()

    /** @return null when [owner] now owns [settingsDir], otherwise the task that claimed it first. */
    fun claim(settingsDir: String, owner: String): String? = claimed.putIfAbsent(settingsDir, owner)
}
