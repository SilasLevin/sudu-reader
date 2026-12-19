package com.sudu.reader.pluginapi

/**
 * Shared ABI contract constants between the SuDu host app and external `.suduplugin` packages.
 *
 * Compatibility uses a two-layer model:
 * 1. [PLUGIN_API_VERSION] is strictly enforced — breaking contract changes bump this integer
 *    and incompatible plugins are rejected before loading.
 * 2. [COMPOSE_ABI] records the Kotlin + Compose BOM toolchain used to build the host.
 *    Minor mismatches produce a soft warning while still allowing loading under the boot crash guard.
 */
object HostAbi {
    const val PLUGIN_API_VERSION: Int = 1
    const val COMPOSE_ABI: String = "kotlin-2.0.21-compose-2024.12.01"
}
