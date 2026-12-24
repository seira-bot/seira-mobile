package bot.seira.companion.core

/**
 * Takes credentials out of text before the phone writes it to disk. Port of `redactSecretsInText` in the desktop's
 * `shared/redact.ts`: only shapes that are unmistakably a credential match, so ordinary text stays as it is.
 *
 * Android's regex engine refuses an unbounded look-behind, so a name before `key=` is matched by its last part only.
 * That can mask more than the desktop does, never less.
 */
object SecretRedaction {
    /** Text over this length is masked whole, so no part of it passes unread. */
    const val SCAN_LIMIT: Int = 2 * 1024 * 1024

    private val marker = Regex("^«redacted \\d+ chars»$")

    private val keyPrefixes = listOf(
        "\\bom[dg]_[A-Za-z0-9_-]{43}(?![A-Za-z0-9_-])",
        "\\bseira_ec_[A-Za-z0-9_-]{43}(?![A-Za-z0-9_-])",
        "\\bsk-(?:ant-|proj-|live-|test-)?[A-Za-z0-9_-]{16,}",
        "\\b(?:sk|rk)_(?:live|test)_[A-Za-z0-9]{16,}",
        "\\bxai-[A-Za-z0-9_-]{20,}",
        "\\bgsk_[A-Za-z0-9]{40,}",
        "\\bcsk-[A-Za-z0-9]{32,}",
        "\\bLLM\\|\\d{6,}\\|[A-Za-z0-9_-]{16,}",
        "\\bhf_[A-Za-z0-9]{30,}",
        "\\bpypi-AgE[A-Za-z0-9_-]{82,}",
        "\\b(?:ghp|gho|ghu|ghs|ghr)_[A-Za-z0-9]{20,}",
        "\\bgithub_pat_[A-Za-z0-9_]{20,}",
        "\\bgl(?:pat|dt|rtr?)-[A-Za-z0-9_-]{20,}(?:\\.[A-Za-z0-9_-]+)*",
        "\\bxox[abposr]-[A-Za-z0-9-]{20,}",
        "\\bxapp-\\d-[A-Za-z0-9-]{20,}",
        "\\b(?:AKIA|ASIA)[0-9A-Z]{16}\\b",
        "\\bAIza[0-9A-Za-z_-]{30,}",
        "\\bnpm_[A-Za-z0-9]{20,}",
        "\\bntn_[A-Za-z0-9]{46}(?![A-Za-z0-9_-])",
        "\\bpplx-[A-Za-z0-9]{48}(?![A-Za-z0-9_-])",
        "\\bwhsec_[A-Za-z0-9_-]{20,}",
        "\\bSG\\.[A-Za-z0-9_-]{22}\\.[A-Za-z0-9_-]{43}(?![A-Za-z0-9_-])",
        "\\bbak_[A-Za-z0-9_-]{20,}",
    ).map { Regex(it) }

    private val pemOpen = Regex("-----BEGIN [A-Z ]*PRIVATE KEY-----")
    private val pemClose = Regex("-----END [A-Z ]*PRIVATE KEY-----")
    private val jwtTail = Regex("\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}")
    private val bearer = Regex("(\\bBearer\\s+)([A-Za-z0-9._~+/=-]{12,})")
    private val basicAuth = Regex(
        "(\\bAuthorization[\"']?\\s*[:=]\\s*[\"']?Basic\\s+)([A-Za-z0-9+/]{4,}={0,2})(?![A-Za-z0-9._~+/=-])",
        RegexOption.IGNORE_CASE,
    )
    private val keyValue = Regex(
        "((?:\\b|(?<=_))(?:api[_-]?key|apikey|secret|token|password|passwd|authorization|auth[_-]?token|" +
            "access[_-]?key|private[_-]?key)s?)([\"']?\\s*[=:]\\s*)([\"']?)([A-Za-z0-9._~+/=-]{8,})\\3",
        RegexOption.IGNORE_CASE,
    )
    private val keySuffixAssignment = Regex(
        "((?<=[A-Za-z0-9_-])[_-]keys?=)([\"']?)([A-Za-z0-9._~+/=-]+)\\2",
        RegexOption.IGNORE_CASE,
    )
    private val keySuffixColon = Regex(
        "((?<=[A-Za-z0-9_-])[_-]keys?[\"']?:[ \\t]*)([\"']?)([A-Za-z0-9._~+/=-]{16,})\\2",
        RegexOption.IGNORE_CASE,
    )
    private val secretFlag = Regex(
        "(--(?:token|password|passwd|api-key|apikey|secret|access-key|auth-token)(?:=|\\s+))([\"']?)(?!-)([A-Za-z0-9._~+/=-]+)\\2",
        RegexOption.IGNORE_CASE,
    )
    private val urlUserInfo = Regex("(://[^\\s/:@'\"]*:)([^\\s/'\"«»]+)(@)")

    private fun mask(value: String): String =
        if (marker.matches(value)) value else "«redacted ${value.length} chars»"

    fun redact(text: String): String {
        if (text.length > SCAN_LIMIT) return "[redacted ${text.length} chars]"
        if (text.length < 8) return text
        var out = maskPemBlocks(text)
        for (pattern in keyPrefixes) out = pattern.replace(out) { mask(it.value) }
        out = maskJwts(out)
        out = bearer.replace(out) { it.groupValues[1] + mask(it.groupValues[2]) }
        out = basicAuth.replace(out) { it.groupValues[1] + mask(it.groupValues[2]) }
        out = keyValue.replace(out) { found ->
            val (key, separator, quote, value) = found.destructured
            "$key$separator$quote${mask(value)}$quote"
        }
        out = keySuffixAssignment.replace(out) { quoted(it) }
        out = keySuffixColon.replace(out) { found ->
            val value = found.groupValues[3]
            val looksLikeKey = value.any { it in '0'..'9' } && value.any { it in 'a'..'z' || it in 'A'..'Z' }
            if (looksLikeKey) quoted(found) else found.value
        }
        out = secretFlag.replace(out) { quoted(it) }
        return urlUserInfo.replace(out) { it.groupValues[1] + mask(it.groupValues[2]) + it.groupValues[3] }
    }

    private fun quoted(found: MatchResult): String {
        val (lead, quote, value) = found.destructured
        return "$lead$quote${mask(value)}$quote"
    }

    /** A block with no END was cut short: the rest of the text is the key. */
    private fun maskPemBlocks(text: String): String {
        if ("-----BEGIN " !in text) return text
        val out = StringBuilder()
        var position = 0
        while (true) {
            val start = pemOpen.find(text, position) ?: break
            val body = start.range.last + 1
            out.append(text, position, body).append('\n')
            val end = pemClose.find(text, body)
            if (end == null) return out.append(mask(text.substring(body).trim())).toString()
            out.append(mask(text.substring(body, end.range.first).trim())).append('\n').append(end.value)
            position = end.range.last + 1
        }
        return out.append(text, position, text.length).toString()
    }

    /** Found from the first dot, then read back to the header, so a long unbroken run costs linear time. */
    private fun maskJwts(text: String): String {
        if ("eyJ" !in text) return text
        val out = StringBuilder()
        var last = 0
        for (tail in jwtTail.findAll(text)) {
            val dot = tail.range.first
            var runStart = dot
            while (runStart > last && isTokenCharacter(text[runStart - 1])) runStart--
            var head = text.indexOf("eyJ", runStart)
            while (head != -1 && head + 11 <= dot && head > 0 && isWordCharacter(text[head - 1])) {
                head = text.indexOf("eyJ", head + 1)
            }
            if (head == -1 || head + 11 > dot) continue
            val end = tail.range.last + 1
            out.append(text, last, head).append(mask(text.substring(head, end)))
            last = end
        }
        return out.append(text, last, text.length).toString()
    }

    private fun isWordCharacter(c: Char) = c in '0'..'9' || c in 'A'..'Z' || c in 'a'..'z' || c == '_'
    private fun isTokenCharacter(c: Char) = isWordCharacter(c) || c == '-'
}
