package ru.cardly.mobile.business

import ru.cardly.core.model.BusinessCard

/** Строит строку vCard 3.0 (CRLF, RFC 2426) для показа QR-кода контакта (совместимо с камерами iOS/Android). */
object VCardBuilder {
    private const val CRLF = "\r\n"
    private const val MAX_QR_NOTE_CHARS = 400

    fun build(contact: BusinessCard): String = buildString {
        fun line(text: String) {
            append(text)
            append(CRLF)
        }
        line("BEGIN:VCARD")
        line("VERSION:3.0")
        val fn = contact.fullName.ifBlank { contact.title }.trim()
        if (fn.isNotEmpty()) {
            val escapedFn = escape(fn)
            line("FN:$escapedFn")
            line("N:$escapedFn;;;;")
        }
        if (contact.company.isNotBlank()) line("ORG:${escape(contact.company.trim())}")
        if (contact.position.isNotBlank()) line("TITLE:${escape(contact.position.trim())}")
        contact.phones.forEach { raw ->
            val phone = dialable(raw)
            if (phone.isNotBlank()) {
                val type = if (raw.contains("факс", ignoreCase = true)) "WORK,FAX" else "CELL"
                line("TEL;TYPE=$type:$phone")
            }
        }
        contact.emails.forEach { email ->
            val trimmed = email.trim()
            if (trimmed.isNotEmpty()) line("EMAIL;TYPE=WORK:${escape(trimmed)}")
        }
        contact.websites.forEach { site ->
            val trimmed = site.trim()
            if (trimmed.isNotEmpty()) {
                val url = if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) trimmed else "https://$trimmed"
                line("URL:$url")
            }
        }
        if (contact.address.isNotBlank()) line("ADR;TYPE=WORK:;;${escape(contact.address.trim())};;;;")
        if (contact.note.isNotBlank()) {
            val trimmedNote = contact.note.trim().take(MAX_QR_NOTE_CHARS)
            line("NOTE:${escape(trimmedNote)}")
        }
        append("END:VCARD")
    }

    private fun escape(value: String): String = value
        .replace("\r\n", "\n")
        .replace("\r", "\n")
        .replace("\\", "\\\\")
        .replace("\n", "\\n")
        .replace(";", "\\;")
        .replace(",", "\\,")
}
