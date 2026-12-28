package org.shindouaris.patches.util

import app.morphe.patcher.patch.*

import app.morphe.patcher.patch.PatchException
import org.w3c.dom.Document


private const val ANDROID_MANIFEST = "AndroidManifest.xml"

internal fun Document.addPermission(name: String) {
    val permissions = getElementsByTagName("uses-permission")
    for (index in 0 until permissions.length) {
        val permission = permissions.item(index)
        if (permission.attributes?.getNamedItem("android:name")?.nodeValue == name) {
            return
        }
    }

    val rooted = documentElement ?: throw PatchException("$ANDROID_MANIFEST has no root element")
    val usesPermission = createElement("uses-permission")
    usesPermission.setAttribute("android:name", name)
    val application = getElementsByTagName("application").item(0)
    if (application != null) {
        rooted.insertBefore(usesPermission, application)
    } else {
        rooted.appendChild(usesPermission)
    }
}
