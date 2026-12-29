// Copyright (C) 2026 Term Organize contributors.
// SPDX-License-Identifier: AGPL-3.0-only

package app.termorganize.core.banner

/**
 * Compile-only shim for release instrumented tests. The debug variant declares this object in its
 * main source set so tests can replace the Banner provider. The release variant always uses the
 * live provider (tools/verify-banner-release.sh enforces that), so this shim only lets the shared
 * test sources compile against the release variant. Setting it changes nothing in release code,
 * and the release smoke test runs on an offline emulator where live Banner calls simply fail.
 */
internal object DebugBannerComposition {
    @Volatile var overrideProvider: BannerProvider? = null
}
