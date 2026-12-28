// Manifest-only adaptation of toidicakhia's Clone app patch for side-by-side testing.
package org.shindouaris.patches.locket.fixes

import app.morphe.patcher.patch.*
import org.shindouaris.patches.locket.LocketCategories
import org.shindouaris.patches.shared.Constants.LOCKET_COMPATIBILITY
import org.shindouaris.patches.shared.Constants.LOCKET_PACKAGE_NAME
import org.w3c.dom.Document
import org.w3c.dom.Element

private val packagePattern = Regex("[a-zA-Z][a-zA-Z0-9_]*(\\.[a-zA-Z][a-zA-Z0-9_]*)+")
private val JAVA_RESERVED_KEYWORDS = setOf("abstract", "assert", "boolean", "break", "byte", "case", "catch", "char",
    "class", "const", "continue", "default", "do", "double", "else", "enum", "extends", "false", "final", "finally",
    "float", "for", "goto", "if", "implements", "import", "instanceof", "int", "interface", "long", "native", "new",
    "null", "package", "private", "protected", "public", "return", "short", "static", "strictfp", "super", "switch",
    "synchronized", "this", "throw", "throws", "transient", "true", "try", "void", "volatile", "while")
private const val RECEIVER_PERMISSION_SUFFIX = ".DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION"

internal fun cloneLocketManifest(manifest: Document, packageName: String, label: String) {
    val root = manifest.documentElement
    if (root.getAttribute("package") != LOCKET_PACKAGE_NAME) {
        throw PatchException("Expected the original Locket package.")
    }
    val app = root.getElementsByTagName("application").item(0) as? Element
        ?: throw PatchException("Missing Locket application in AndroidManifest.xml.")

    // ponytail: 2.5.2 uses one literal, package-prefixed authority per provider.
    // Recheck the manifest and the DEX authority lookups when adding another target.
    val providers = app.getElementsByTagName("provider")
    val renamedProviders = (0 until providers.length).map { i ->
        val provider = providers.item(i) as Element
        val authority = provider.getAttribute("android:authorities")
        if (!authority.startsWith("$LOCKET_PACKAGE_NAME.") || ';' in authority) {
            throw PatchException("Unexpected Locket provider: $authority")
        }
        provider to (packageName + authority.removePrefix(LOCKET_PACKAGE_NAME))
    }

    root.setAttribute("package", packageName)
    app.setAttribute("android:label", label)
    for ((provider, authority) in renamedProviders) provider.setAttribute("android:authorities", authority)

    val originalPermissionPrefix = "$LOCKET_PACKAGE_NAME."
    val renamedPermissions = mutableSetOf<String>()
    val declaredPermissions = root.getElementsByTagName("permission")
    for (i in 0 until declaredPermissions.length) {
        val permission = declaredPermissions.item(i) as Element
        val name = permission.getAttribute("android:name")
        if (name.startsWith(originalPermissionPrefix)) {
            renamedPermissions.add(name)
            permission.setAttribute("android:name", packageName + name.removePrefix(LOCKET_PACKAGE_NAME))
        }
    }
    val usesPermissions = root.getElementsByTagName("uses-permission")
    for (i in 0 until usesPermissions.length) {
        val permission = usesPermissions.item(i) as Element
        val name = permission.getAttribute("android:name")
        if (name in renamedPermissions || name == LOCKET_PACKAGE_NAME + RECEIVER_PERMISSION_SUFFIX) {
            permission.setAttribute("android:name", packageName + name.removePrefix(LOCKET_PACKAGE_NAME))
        }
    }

    val aliases = app.getElementsByTagName("activity-alias")
    val originalLauncher = "$LOCKET_PACKAGE_NAME.MainActivity"
    for (i in 0 until aliases.length) {
        val alias = aliases.item(i) as Element
        val name = alias.getAttribute("android:name")
        if (!name.startsWith(originalLauncher)) continue
        alias.setAttribute("android:label", label)
        // Locket 2.5.2's icon picker hardcodes the initial alias and builds the rest from getPackageName().
        if (name != originalLauncher) {
            alias.setAttribute("android:name", packageName + name.removePrefix(LOCKET_PACKAGE_NAME))
        }
    }
}

@Suppress("unused")
val locketCloneAppPatch = patch(
    name = "Clone Locket",
    description = "Install Locket alongside the original with separate app data. Use a unique package name " +
        "for each clone. Some sign-in methods and app links may not work.",
    default = false,
) {
    compatibleWith(LOCKET_COMPATIBILITY)
    category(LocketCategories.EXPERT)

    val clonePackage by stringOption(
        key = "packageName",
        title = "Package name",
        description = "Use a unique Android package name. Keep it unchanged to update an existing clone.",
        default = "$LOCKET_PACKAGE_NAME.morphe",
        required = true,
        validator = {
            it != null &&
                it != LOCKET_PACKAGE_NAME &&
                it.length <= 223 &&
                packagePattern.matches(it) &&
                it.split('.').none { segment -> segment in JAVA_RESERVED_KEYWORDS }
        },
    )
    val appName by stringOption(
        key = "appName",
        title = "App name",
        description = "Name shown in the launcher for every Locket icon.",
        default = "Locket Dio",
        required = true,
        validator = { name ->
            !name.isNullOrBlank() && name == name.trim() && name.first() !in "@?" && name.none { it.isISOControl() }
        },
    )

    execute {
        document("AndroidManifest.xml").use { manifest ->
            cloneLocketManifest(manifest, clonePackage!!, appName!!)
        }
    }
}
