package cc.ysocial.shared.contract

import cc.ysocial.shared.contract.serialization.LenientListSerializer
import kotlinx.serialization.Serializable

/** Response of `GET /api/legal/operator`: who runs this server, for the imprint and the privacy policy. */
@Serializable
data class Operator(
    val name: String,
    /** One entry per line. */
    val address: List<String> = emptyList(),
    val email: String,
    /** Whether uploads are compared with known abuse material. */
    val hashMatching: Boolean = false,
    val contacts: OperatorContacts = OperatorContacts(),
)

/** Where to write about [privacy] and [abuse]; null when the server has no address for it. */
@Serializable
data class OperatorContacts(val privacy: String? = null, val abuse: String? = null)

/** A section of the terms of use that a moderation decision can refer to, e.g. `5.2`. */
@Serializable
data class TermsClause(val id: String, val title: String)

/** Response of `GET /api/legal/terms`. [version] is the date of the terms people have to accept. */
@Serializable
data class Terms(
    val version: String,
    val clauses: List<TermsClause> = emptyList(),
    @Serializable(with = LegalCategoryListSerializer::class)
    val legalCategories: List<LegalCategory> = emptyList(),
)

/** A category this version doesn't know is left out rather than failing the terms. */
internal object LegalCategoryListSerializer : LenientListSerializer<LegalCategory>(LegalCategory.serializer())
