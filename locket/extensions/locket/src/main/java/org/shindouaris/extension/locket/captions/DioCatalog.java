package org.shindouaris.extension.locket.captions;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.shindouaris.extension.locket.LocketStrings;

/** Offline snapshot of getAllOverlaysV2, 2026-12-28. Remote images use local emoji. */
public final class DioCatalog {
    private DioCatalog() {}

    // Section, stable ID, emoji, optional copy, top, bottom, foreground (CSS RGBA).
    static final String[][] ROWS = {
        {"overlay_season", "winter_is_coming", "❄️", "Xin chào Mùa Đông", "#E0F7FA", "#81D4E8", "#164E63"},
        {"overlay_season", "autumn_2026", "🍂", "Xin chào Mùa Thu", "#FFE0A0", "#F6A53A", "#FFFFFF"},
        {"overlay_holiday_captions", "thanksgiving_2026", "🦃", "Happy Thanksgiving!", "#CEAF76", "#91643E", "#FFFFFF"},
        {"overlay_holiday_captions", "hanukkah_2026", "🕎", "Happy Hanukkah!", "#2539B6", "#4862F7", "#FFFFFF"},
        {"overlay_holiday_captions", "new_years_day_2027", "💫", "Xin chào 2027!", "#3B00EC", "#823FFF", "#FFFFFF"},
        {"overlay_holiday_captions", "new_years_day_2027_alternate", "", "2027", "#FF0062", "#FF783F", "#FFFFFF"},
        {"overlay_holiday_captions", "christmas_eve_2026", "🕯️", "Giáng sinh an lành", "#2FA85F", "#176B3A", "#FFFFFF"},
        {"overlay_holiday_captions", "christmas_day_2026", "🎄", "Giáng sinh an lành", "#E53935", "#A81818", "#FFFFFF"},
        {"overlay_holiday_captions", "black_friday_2026", "🛍️", "Black Friday", "#1A1A1A", "#454545", "#FFFFFF"},
        {"overlay_holiday_captions", "new_years_eve_2026", "🥂", "Xin chào 2027!", "#FFC64B", "#FFEDBF", "#643F00"},
        {"overlay_holiday_captions", "teachers_day_2025", "📓", "Tôn vinh thầy cô", "#355445", "#4F7560", "#FFFFFF"},
        {"suggest", "galaxy", "", "", "#5733FF", "#FF33B5", "#FFFFFF"},
        {"suggest", "peachy", "", "", "#FF9500", "#FF2D95", "#FFFFFF"},
        {"suggest", "sunset", "", "", "#FF5733", "#FFC300", "#FFFFFF"},
        {"suggest", "aqua_fresh", "", "", "#33FF57", "#33CFFF", "#FFFFFF"},
        {"suggest", "cotton_candy", "", "", "#00B5FF", "#FFB6C1", "#FFFFFF"},
        {"suggest", "bubblegum", "", "", "#FF85B3", "#FFDDC1", "#333333"},
        {"suggest", "ocean", "", "", "#00C6FF", "#0072FF", "#FFFFFF"},
        {"decorative", "cool_korean", "", "쌈뽕 ✨", "#E08AFF", "#FFA5E7", "#000000E6"},
        {"decorative", "food_korean", "", "존맛 😋", "#FFD658", "#FFD658", "#000000"},
        {"decorative", "miss_you_korean", "", "보고 싶어 🥺", "#6D9EEB", "#6D9EEB", "#FFFFFF"},
        {"decorative", "party_time", "🪩", "Party Time!", "#5EFFF5", "#FCFF57", "#000000E6"},
        {"decorative", "good_morning", "☀️", "Good morning", "#EF7402", "#EABF0F", "#FFFFFFE5"},
        {"decorative", "goodnight", "🌙", "Goodnight", "#370C6F", "#575CD4", "#FFFFFFE6"},
        {"decorative", "miss_you", "🥰", "Miss you", "#EC0C00", "#FF493F", "#FFFFFFDB"},
        {"decorative", "ootd", "🕶", "OOTD", "#FFFFFF", "#DBDBDB", "#101010E6"},
        {"decorative_by_locketdio", "felling-happy", "💝", "Cảm thấy hạnh phúc", "#F9D3E0", "#EE719E", "#FFFFFF"},
        {"decorative_by_locketdio", "coffee_time", "☕", "Coffee Time!", "#B48E72", "#4B2C20", "#FFFFFFE6"},
        {"decorative_by_locketdio", "wedding_times", "💍", "Wedding Time!", "#FFE4E1", "#E73C7E", "#FFFFFFE6"},
        {"decorative_by_locketdio", "feeling_cute", "🌷", "Feeling Cute", "#FFB199", "#FF6A88", "#FFFFFFE6"},
        {"decorative_by_locketdio", "snake_vibes", "🐍", "Snake Vibes", "#8BFF4D", "#055200", "#FFFFFFE6"},
        {"decorative_by_locketdio", "mixue_times", "🍦", "Mixue Time!", "#E0F7FA", "#FFCDD2", "#4E0000E6"},
        {"decorative_by_locketdio", "locket_times", "📸", "Locket Time!", "#FFDEE9", "#B5FFFC", "#202020E6"},
        {"decorative_by_locketdio", "cinema_theme_001", "🎬", "Cinema Time!", "#3B3B5A", "#1C1C2E", "#FFFFFFE6"},
        {"decorative_by_locketdio", "dating_times", "💕", "Dating Time!", "#FF9A9E", "#F6416C", "#FFFFFFE6"},
        {"decorative_by_locketdio", "graduation_theme_001", "🎓", "Happy Graduation Day!", "#4E4C8C", "#1E1E2F", "#FFFFFFE6"},
        {"decorative_by_locketdio", "shopping_time", "🛍️", "Shopping Time!", "#FFF1EB", "#ACE0F9", "#1A1A1A"},
        {"decorative_by_locketdio", "dinner_times", "🍽️", "Dinner Time!", "#FFD3A5", "#FD6585", "#FFFFFFE6"},
        {"decorative_by_locketdio", "chilling_time", "🌴", "Chilling Time!", "#D8B4FE", "#FBCFE8", "#3A0D3C"},
        {"caption_icon_v2", "christmas", "🎄", "", "#373742", "#1E1E25", "#FFFFFFE6"},
        {"caption_icon_v2", "valentines", "💝", "", "#373742", "#1E1E25", "#FFFFFFE6"},
        {"caption_icon_v2", "st_patricks", "☘", "", "#373742", "#1E1E25", "#FFFFFFE6"},
        {"caption_icon_v2", "halloween", "🎃", "", "#373742", "#1E1E25", "#FFFFFFE6"},
        {"star_sign", "star_sign_aries", "♈", "Mùa Bạch Dương", "#FF2400", "#FF5733", "#FFFFFF"},
        {"star_sign", "star_sign_taurus", "♉", "Mùa Kim Ngưu", "#55BE55", "#228B22", "#FFFFFF"},
        {"star_sign", "star_sign_gemini", "♊", "Mùa Song Tử", "#FFFF00", "#FFED01", "#875F02"},
        {"star_sign", "star_sign_cancer", "♋", "Mùa Cự Giải", "#C0D0E5", "#B0C4DE", "#0A274C"},
        {"star_sign", "star_sign_leo", "♌", "Mùa Sư Tử", "#FFD700", "#FFF01A", "#392B03"},
        {"star_sign", "star_sign_virgo", "♍", "Mùa Xử Nữ", "#808000", "#9E9E1E", "#FFFFFF"},
        {"star_sign", "star_sign_libra", "♎", "Mùa Thiên Bình", "#FFB6C1", "#FFDDEA", "#A02D42"},
        {"star_sign", "star_sign_scorpio", "♏", "Mùa Bọ Cạp", "#A23E48", "#5C1A1B", "#FFFFFF"},
        {"star_sign", "star_sign_sagittarius", "♐", "Mùa Nhân Mã", "#800080", "#B030B0", "#FFFFFF"},
        {"star_sign", "star_sign_capricorn", "♑", "Mùa Ma Kết", "#36454F", "#697881", "#FFFFFF"},
        {"star_sign", "star_sign_aquarius", "♒", "Mùa Bảo Bình", "#A0E7E5", "#0096C7", "#003178"},
        {"star_sign", "star_sign_pisces", "♓", "Mùa Song Ngư", "#B5EAD7", "#5F9EA0", "#006B61"},
    };

    static String title(String section) {
        return LocketStrings.t("locket.dio_group_" + section);
    }

    static LocketCaptionPresets.CustomCard card(String[] row, String text) {
        return new LocketCaptionPresets.CustomCard(row[2], text, row[4], "", row[5], row[6]);
    }

    /** Text-free designs are available in the editor only, never send placeholder text. */
    public static JSONArray appendTo(JSONArray catalog) throws JSONException {
        String previous = null;
        JSONArray items = null;
        for (String[] row : ROWS) {
            if (row[3].isEmpty()) continue;
            if (!row[0].equals(previous)) {
                previous = row[0];
                String title = "Dio ? " + title(previous);
                catalog = LocketCaptionPresets.removeSectionByTitle(catalog, title);
                items = new JSONArray();
                catalog.put(new JSONObject().put("section", title).put("items", items));
            }
            JSONObject caption = new JSONObject().put("type", "static_content")
                    .put("text", row[3]).put("text_color", row[6]).put("max_lines", 1)
                    .put("background", new JSONObject().put("colors", new JSONArray().put(row[4]).put(row[5])));
            if (!row[2].isEmpty()) caption.put("icon", new JSONObject().put("type", "emoji").put("data", row[2]));
            items.put(new JSONObject().put("overlay_id", "caption:dio_" + row[1])
                    .put("source", "remote").put("caption", caption));
        }
        return catalog;
    }
}
