package org.shindouaris.extension.locket.captions;

import org.shindouaris.extension.locket.LocketStrings;
import org.shindouaris.extension.locket.captions.LocketCaptionPresets.CustomCard;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

/** Local adapter for the decorative caption formats used by Locket-Dio. */
final class DioCaption {
    private DioCaption() {}

    static CustomCard[] templates() {
        return new CustomCard[]{
            new CustomCard("📰", LocketStrings.t("locket.dio_news"), "#FF383C", "", "#FD0005", "#FFFFFF"),
            new CustomCard("❝", LocketStrings.t("locket.dio_quote"), "#FFFFFF", "", "#FFFFFF", "#111111"),
            new CustomCard("❤️", "inlove", "#FFECF2", "", "#FFC3DC", "#921139"),
            new CustomCard("🔥", "Streak", "#FFD25F", "", "#EAA900", "#231600"),
            new CustomCard("💬", LocketStrings.t("locket.dio_prompt"), "#685AF7", "#5135D9"),
            new CustomCard("🏃", LocketStrings.t("locket.dio_steps"), "#FF5E00", "#FF2E00"),
            new CustomCard("🔋", "{battery}", "#1D976C", "#13784F")
        };
    }

    static CustomCard parse(String raw) throws JSONException {
        if (raw.length() > 8192) throw new IllegalArgumentException();
        JSONObject obj = new JSONObject(raw);
        String text = obj.optString("text", "").trim();
        if (text.isEmpty()) text = obj.optString("caption", "").trim();
        JSONObject icon = obj.optJSONObject("icon");
        String emoji = icon == null ? obj.optString("emoji", "")
                : "emoji".equals(icon.optString("type")) ? icon.optString("data", "") : "";
        JSONObject bg = obj.optJSONObject("background");
        JSONArray colors = bg == null ? obj.optJSONArray("background") : bg.optJSONArray("colors");
        if (colors == null || colors.length() == 0) colors = obj.optJSONArray("colors");
        String from = obj.optString("color_top", obj.optString("colortop", "#232526"));
        String to = obj.optString("color_bottom", obj.optString("colorbottom", from));
        String mid = "";
        if (colors != null && colors.length() > 0) {
            from = colors.getString(0);
            to = colors.getString(colors.length() - 1);
            if (colors.length() >= 3) mid = colors.getString(colors.length() / 2);
        }
        String ink = obj.optString("text_color", obj.optString("color", "#FFFFFF"));
        CustomCard card = new CustomCard(emoji, text, from, mid, to, ink);
        if (text.isEmpty() || !text.equals(card.text) || !emoji.equals(card.emoji)
                || !from.equals(card.fromHex) || !mid.equals(card.midHex)
                || !to.equals(card.toHex) || !ink.equals(card.textColorHex)) {
            throw new IllegalArgumentException();
        }
        return card;
    }
}
