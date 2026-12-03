package blbl.cat3399.core.prefs

/** 每类空降片段的处理方式（按 PiliPlus 的五种）。 */
enum class SponsorBlockActionMode(
    val prefValue: String,
    val label: String,
) {
    ALWAYS_SKIP("always", "总是跳过"),
    SKIP_ONCE("once", "跳过一次"),
    MANUAL("manual", "手动跳过"),
    VISUAL_ONLY("visual", "仅显示"),
    DISABLED("off", "禁用"),
    ;

    companion object {
        val ordered: List<SponsorBlockActionMode> = entries.toList()

        fun fromPrefValue(value: String?): SponsorBlockActionMode =
            entries.firstOrNull { it.prefValue == value?.trim() } ?: ALWAYS_SKIP
    }
}
