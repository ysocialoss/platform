import { env } from "./config.ts";
import { contactAddresses } from "./legal.ts";

const authority =
  "Unabhängiges Landeszentrum für Datenschutz Schleswig-Holstein (ULD), Holstenstraße 98, 24103 Kiel, https://www.datenschutzzentrum.de";

export function exportReadme({ appOrigin, createdAt }: { appOrigin: string; createdAt: Date }) {
  const operator = [env.OPERATOR_NAME, ...(env.OPERATOR_ADDRESS?.split("|").map((line) => line.trim()) ?? [])].filter(Boolean).join(", ");
  const contact = contactAddresses().privacy;
  return `ysocial - Datenexport / data export
Erstellt / created: ${createdAt.toISOString()}

=== DEUTSCH ===

Diese Kopie deiner personenbezogenen Daten erhältst du nach Art. 15 und Art. 20 DSGVO.
${operator ? `Verantwortlicher: ${operator}\n` : ""}${contact ? `Kontakt zum Datenschutz: ${contact}\n` : ""}
Inhalt
- Alle JSON-Dateien sind in UTF-8 gespeichert, Zeitangaben folgen ISO 8601 in UTC.
- media/ enthält deine Bilder aus Beiträgen, Entwürfen und Event-Einreichungen, Avatare, Banner, Sprachnachrichten und Audiodateien. Bilder liegen meist im Format AVIF vor, das aktuelle Browser öffnen.
- media.json führt jede Mediendatei mit ihrem Status auf: included (enthalten), missing (nicht mehr vorhanden), unreadable (nicht lesbar), withheld (zurückgehalten).
- Große Exporte bestehen aus mehreren ZIP-Dateien. Lade alle Teile herunter.
- Direktnachrichten sind Ende-zu-Ende-verschlüsselt. Der Export enthält nur ihre Metadaten und den verschlüsselten Text.

Informationen nach Art. 15 Abs. 1 und 2 DSGVO
- Zwecke, Rechtsgrundlagen, Datenkategorien, Empfänger, Speicherdauer, Herkunft der Daten und Garantien für Übermittlungen in Drittländer stehen in der Datenschutzerklärung: ${appOrigin}/legal/privacy
- Moderationsentscheidungen über dich, auch automatisierte, stehen in moderation_decisions.json.
- Du hast das Recht auf Berichtigung, Löschung, Einschränkung der Verarbeitung, Datenübertragbarkeit und Widerspruch.
- Du kannst dich bei einer Aufsichtsbehörde beschweren, zum Beispiel: ${authority}

Was dieser Export grundsätzlich nicht enthält
Dieser Hinweis steht unverändert in jedem Export und sagt nichts über dein Konto aus. Nicht enthalten sind Meldungen anderer Personen und Unterlagen zu Sicherheitsprüfungen, soweit Rechte und Freiheiten Dritter (Art. 15 Abs. 4 DSGVO) oder Geheimhaltungsinteressen (§ 29 Abs. 1 BDSG) entgegenstehen, als rechtswidrig entfernte Medien sowie Zugangsdaten und Schlüssel. ${contact ? "Fragen dazu beantworten wir unter der oben genannten Adresse." : "Fragen dazu beantworten wir über das Kontaktformular."}

Bewahre diese Datei sicher auf. Sie enthält persönliche Daten, auch über Personen, mit denen du zu tun hattest.

=== ENGLISH ===

You receive this copy of your personal data under Art. 15 and Art. 20 GDPR.
${operator ? `Controller: ${operator}\n` : ""}${contact ? `Privacy contact: ${contact}\n` : ""}
Contents
- All JSON files are UTF-8. Timestamps follow ISO 8601 in UTC.
- media/ holds your images from posts, drafts and event submissions, avatars, banner, voice notes and audio files. Most images are AVIF files, which current browsers can open.
- media.json lists every media file with its status: included, missing (no longer stored), unreadable or withheld.
- Large exports consist of several ZIP files. Download all parts.
- Direct messages are end-to-end encrypted. The export contains only their metadata and the encrypted text.

Information under Art. 15(1) and (2) GDPR
- Purposes, legal bases, categories of data, recipients, retention, sources and safeguards for transfers to third countries are described in the privacy policy: ${appOrigin}/legal/privacy
- Moderation decisions about you, including automated ones, are in moderation_decisions.json.
- You have the right to rectification, erasure, restriction of processing, data portability and to object.
- You can complain to a supervisory authority, for example: ${authority}

What this export never contains
This notice is the same in every export and says nothing about your account. It leaves out reports made by other people and records of safety reviews where the rights and freedoms of others (Art. 15(4) GDPR) or confidentiality interests (Section 29(1) BDSG) stand in the way, media removed as illegal, and credentials and keys. ${contact ? "Write to the address above if you have questions." : "Use the contact form if you have questions."}

Keep this file safe. It contains personal data, including about people you interacted with.
`;
}
