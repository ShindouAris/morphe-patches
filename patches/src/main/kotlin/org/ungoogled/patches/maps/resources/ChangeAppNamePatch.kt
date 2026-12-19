package org.ungoogled.patches.maps.resources

import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.resourcePatch
import app.morphe.patcher.patch.stringOption
import org.ungoogled.patches.shared.Constants.COMPATIBILITY_MAPS
import org.w3c.dom.Element

/**
 * Every manifest `<application>`/`<activity>`/`<activity-alias>` label points
 * at the same string, @string/MAPS_APP_NAME, which the language splits
 * override per locale -- editing that string directly would lose the change
 * to whichever split matches the device's locale. Instead every label is
 * repointed at a NEW string the base module alone defines, so no split can
 * shadow it. In-app copy that says "Maps" is untouched; only the launcher
 * and app-switcher labels change.
 */
private const val STOCK_LABEL = "@string/MAPS_APP_NAME"
private const val NEW_LABEL = "@string/ungoogled_app_name"
private const val MIMAP_NAME = "MiMap"
private const val MIMAP_BUILD = 1

@Suppress("unused")
val changeAppNamePatch = resourcePatch(
    name = "Change app name",
    description = "Sets the launcher name and app switcher label. The default MiMap name also applies the MiMap build version.",
    default = true,
) {
    compatibleWith(COMPATIBILITY_MAPS)

    val appName = stringOption(
        key = "appName",
        default = MIMAP_NAME,
        title = "App name",
        description = "The name shown under the launcher icon and in the app switcher.",
        required = true,
    )

    execute {
        val name = appName.value!!
        var relabeled = 0
        document("AndroidManifest.xml").use { manifest ->
            if (name == MIMAP_NAME) {
                val root = manifest.documentElement
                val baseCode = root.getAttribute("android:versionCode").toIntOrNull()
                    ?: throw PatchException("Google Maps version code was not found")
                val baseName = root.getAttribute("android:versionName").ifEmpty {
                    throw PatchException("Google Maps version name was not found")
                }
                root.setAttribute("android:versionCode", (baseCode + MIMAP_BUILD).toString())
                root.setAttribute("android:versionName", "$baseName-mimap.$MIMAP_BUILD")
            }
            val elements = manifest.getElementsByTagName("*")
            for (i in 0 until elements.length) {
                val element = elements.item(i) as Element
                if (element.getAttribute("android:label") == STOCK_LABEL) {
                    element.setAttribute("android:label", NEW_LABEL)
                    relabeled++
                }
            }
        }
        if (relabeled == 0) {
            throw PatchException("no manifest labels reference $STOCK_LABEL")
        }

        document("res/values/strings.xml").use { strings ->
            val resources = strings.getElementsByTagName("resources").item(0) as Element
            val stringElement = strings.createElement("string")
            stringElement.setAttribute("name", "ungoogled_app_name")
            stringElement.textContent = name
            resources.appendChild(stringElement)
        }
    }
}
