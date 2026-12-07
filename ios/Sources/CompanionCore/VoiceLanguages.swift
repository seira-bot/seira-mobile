import Foundation

/// A language the person can pick for dictation.
public struct LanguageChoice: Equatable, Sendable {
    public let tag: String
    public let name: String

    public init(tag: String, name: String) {
        self.tag = tag
        self.name = name
    }
}

/// The speech languages that Settings offers for dictation. A name is written
/// in its own language, so a person finds theirs in a list that they cannot
/// read. The phone decides which of these its recognizer can use.
public enum VoiceLanguages {
    public static let choices: [LanguageChoice] = [
        LanguageChoice(tag: "en-US", name: "English (US)"),
        LanguageChoice(tag: "en-GB", name: "English (UK)"),
        LanguageChoice(tag: "id-ID", name: "Bahasa Indonesia"),
        LanguageChoice(tag: "de-DE", name: "Deutsch"),
        LanguageChoice(tag: "es-ES", name: "Español (España)"),
        LanguageChoice(tag: "es-MX", name: "Español (México)"),
        LanguageChoice(tag: "fr-FR", name: "Français"),
        LanguageChoice(tag: "hi-IN", name: "हिन्दी"),
        LanguageChoice(tag: "it-IT", name: "Italiano"),
        LanguageChoice(tag: "ja-JP", name: "日本語"),
        LanguageChoice(tag: "ko-KR", name: "한국어"),
        LanguageChoice(tag: "pl-PL", name: "Polski"),
        LanguageChoice(tag: "pt-BR", name: "Português (Brasil)"),
        LanguageChoice(tag: "pt-PT", name: "Português (Portugal)"),
        LanguageChoice(tag: "ru-RU", name: "Русский"),
        LanguageChoice(tag: "tr-TR", name: "Türkçe"),
        LanguageChoice(tag: "uk-UA", name: "Українська"),
        LanguageChoice(tag: "vi-VN", name: "Tiếng Việt"),
        LanguageChoice(tag: "zh-CN", name: "简体中文"),
        LanguageChoice(tag: "zh-TW", name: "繁體中文"),
        LanguageChoice(tag: "ar-SA", name: "العربية"),
        LanguageChoice(tag: "nl-NL", name: "Nederlands"),
        LanguageChoice(tag: "th-TH", name: "ไทย"),
    ]

    /// A stored value that this build does not list reads as "follow the phone" (nil).
    public static func fromStored(_ stored: String?) -> String? {
        choices.first { $0.tag == stored }?.tag
    }
}
