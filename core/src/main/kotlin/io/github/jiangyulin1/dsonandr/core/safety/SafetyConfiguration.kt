package io.github.jiangyulin1.dsonandr.core.safety

import kotlinx.serialization.Serializable

@Serializable
data class SafetyConfiguration(
    val autoAllowReadOnly: Boolean = true,
    val fullAutoAuthorize: Boolean = false,
    val allowSessionWaivers: Boolean = true,
    val extraProtectedPackages: Set<String> = emptySet(),
) {
    fun policy(additional: BlacklistPolicy = BlacklistPolicy()): BlacklistPolicy {
        val mandatory=BlacklistPolicy()
        return BlacklistPolicy(mandatory.protectedPackages+additional.protectedPackages+extraProtectedPackages,
            mandatory.forbiddenPathPrefixes+additional.forbiddenPathPrefixes)
    }
}
