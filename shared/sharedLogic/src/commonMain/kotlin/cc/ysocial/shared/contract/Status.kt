package cc.ysocial.shared.contract

import kotlinx.serialization.Serializable

/**
 * Response of `GET /api/status`: whether the service works, and the state of each dependency it
 * checks. States are kept as text so a new component or state from the server still decodes.
 */
@Serializable
data class ServiceStatus(
    /** [OK], [DEGRADED] (a dependency is down, the service still works) or [UNAVAILABLE]. */
    val status: String,
    /**
     * Dependency name (`database`, `r2`, `klipy`, `cns`) to [OK], [UNAVAILABLE] or
     * [RATE_LIMITED].
     */
    val components: Map<String, String> = emptyMap(),
) {
    val isOk: Boolean get() = status == OK
    val isDegraded: Boolean get() = status == DEGRADED
    val isUnavailable: Boolean get() = status == UNAVAILABLE

    /** Names of the components that are not [OK]. */
    val failingComponents: List<String> get() = components.filterValues { it != OK }.keys.toList()

    companion object {
        const val OK = "ok"
        const val DEGRADED = "degraded"
        const val UNAVAILABLE = "unavailable"
        const val RATE_LIMITED = "rate_limited"
    }
}
