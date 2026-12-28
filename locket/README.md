# Locket Camera + Dio

Add the [Locket source](https://raw.githubusercontent.com/ShindouAris/morphe-patches/dev/locket/patches-bundle.json)
as a remote patch source in Morphe Manager.

Build from the repository root with the included Gradle Wrapper.

`./gradlew -p locket :patches:buildAndroid`

The standalone bundle is written to `locket/patches/build/libs/`.

- **Locket Widget 2.6.2** (stable build 688) on Android 10+ includes camera controls,
  film styles, dual camera, photo editing and video options from
  [toidicakhia's camera patches](https://github.com/toidicakhia/morphe-app-patches/tree/5e875106f533658a7bf9cbad92ea4f07d1ce05d5/patches/src/main/kotlin/me/toidicakhia/patches/locket/camera).
  Use the split APK bundle for build 688. Configure the camera in Locket Extra.
  Camera Styles approximates the effect in the preview and applies it to still images.
  Recorded video frames keep their original colors.
  In Custom Captions Studio, tap **Breaking news** to type and preview a headline, then
  save it to the custom caption picker. Headlines stay local until you share a moment.
  Import Dio accepts a single JSON object with text, emoji and gradient colors.
  Native polls, reviews and music use the Locket caption picker.
  **AI quotes** is optional. It sends a JPEG preview to Gemini or a user-configured
  HTTPS service compatible with Dio's `/generateCaption` only after you tap **Send image**.
  Supply your own key or token per request. The patch does not store it.
