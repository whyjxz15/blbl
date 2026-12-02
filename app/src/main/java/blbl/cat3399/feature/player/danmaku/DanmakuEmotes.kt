package blbl.cat3399.feature.player.danmaku

import blbl.cat3399.core.emote.ReplyEmotePanelRepository
import blbl.cat3399.core.model.Danmaku

/**
 * Resolves a `[name]` token to an emote image url.
 *
 * Live danmaku ships its own emote set per message (room emotes included), so those win; the
 * reply panel repository is the fallback used by VOD/comment danmaku where the payload only has
 * plain text.
 */
internal fun Danmaku.emoteUrlForToken(token: String): String? {
    emoteUrls[token]?.takeIf { it.startsWith("http") }?.let { return it }
    return ReplyEmotePanelRepository.urlForToken(token)?.takeIf { it.startsWith("http") }
}
