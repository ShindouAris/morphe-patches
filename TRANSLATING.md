# Translate Google Maps Mod

You can contribute translations through a GitHub pull request. This guide covers the text added by the Maps patches, including the **Customization** screens and the spoken speed limit announcements. The original Google Maps interface uses Google's translations.

## Spoken speed limit announcements

1. Open the [English strings file](patches/src/main/resources/maps/limit-voice/values/strings.xml).
2. Copy it into a sibling Android locale folder. For example, create `values-fr/strings.xml` for French or `values-pt-rBR/strings.xml` for Brazilian Portuguese. To revise an existing translation, edit its file in place.
3. Translate the text for both entries. Keep the resource names unchanged and place `%1$d` where the speed should be spoken. Keep a pause before the number where natural in your language. The number always represents kilometers per hour.
4. If you added a folder, add its name on its own line in the [locale index](patches/src/main/resources/maps/limit-voice/index.txt) so the patch includes it.

| Resource | When Maps reads it |
| --- | --- |
| `ua_waze_limit_current` | The current speed limit changes |
| `ua_waze_limit_ahead` | Waze Mod reports a different speed limit ahead |

Here is a French example for the current limit.

```xml
<string name="ua_waze_limit_current">Limite de vitesse, %1$d kilomètres par heure</string>
```

The text follows the Maps app language and falls back to English if a translation is missing. Google Maps handles voice playback. For an audio test, select the corresponding guidance voice if it is available.

## Customization interface

The mod's interface currently supports English and Vietnamese. To fix or add a Vietnamese translation, edit [Vi.java](extensions/extension/src/main/java/org/ungoogled/ui/Vi.java). Keep the first argument of each `p("English", "Vietnamese")` entry identical to the English text used by the interface. Edit the second argument and keep any placeholders.

Adding another interface language requires an extension code change. If you want to contribute one, open a GitHub issue with the language and the screens you can translate. Spoken speed limit translations can be submitted independently using the XML files above.

## Test and submit

1. Fork the repository and open a pull request with your translation changes. Include the language and any screens or announcements you translated.
2. If you can build the patch, apply it to the [supported Maps version](README.md#about) and switch Maps to the language you translated. For speech, enable **Android Auto Car App Library** when patching. In Maps, select **Waze Mod** under **Customization → Alert source** and enable **Announce Waze speed limits**.
3. In the pull request, say which strings you checked in the app and whether you tested the audio. For interface changes, include a screenshot if available.
