package io.github.otoha.core

import java.util.Locale
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement

internal data class DeclaredLanguageEdition(
    val workNumber: String,
    val lang: String = "",
    val label: String = "",
    val displayOrder: Int? = null,
)

internal data class PlayableEditionCandidate(
    val ref: WorkRef,
    val workNumber: String = "",
    val parentWorkNumber: String = "",
    val lang: String = "",
    val label: String = "",
    val title: String = "",
    val isOriginal: Boolean = false,
)

internal data class DlsiteLanguageRecord(
    val workNumber: String,
    val title: String = "",
    val isOriginal: Boolean = false,
    val isParent: Boolean = false,
    val isChild: Boolean = false,
    val originalWorkNumber: String = "",
    val parentWorkNumber: String = "",
    val childWorkNumbers: List<String> = emptyList(),
    val lang: String = "",
    val declaredEditions: List<DeclaredLanguageEdition> = emptyList(),
)

private val dlsiteLanguageJson = Json { ignoreUnknownKeys = true }

@Serializable
private data class DlsiteDeclaredEditionDto(
    val workno: String = "",
    val lang: String? = null,
    val label: String? = null,
    @SerialName("edition_type") val editionType: String? = null,
    @SerialName("display_order") val displayOrder: Int? = null,
)

@Serializable
private data class DlsiteTranslationInfoDto(
    @SerialName("is_original") val isOriginal: Boolean = false,
    @SerialName("is_parent") val isParent: Boolean = false,
    @SerialName("is_child") val isChild: Boolean = false,
    @SerialName("original_workno") val originalWorkno: String? = null,
    @SerialName("parent_workno") val parentWorkno: String? = null,
    @SerialName("child_worknos") val childWorknos: List<String> = emptyList(),
    val lang: String? = null,
)

@Serializable
private data class DlsiteProductLanguageDto(
    val workno: String = "",
    @SerialName("work_name") val workName: String = "",
    @SerialName("translation_info") val translationInfo: JsonElement = JsonNull,
    @SerialName("language_editions") val languageEditions: JsonElement = JsonNull,
)

/** Reads translation hierarchy and declared language editions for a specific DLsite work number. */
internal fun parseDlsiteLanguageRecord(body: String, workNumber: String): DlsiteLanguageRecord? {
    val products = try {
        dlsiteLanguageJson.decodeFromString<List<DlsiteProductLanguageDto>>(body)
    } catch (error: SerializationException) {
        throw SourceException("无法解析 DLsite 多语言资料，请稍后重试").apply { initCause(error) }
    }
    if (products.isEmpty()) return null
    val product = products.firstOrNull { it.workno.equals(workNumber, ignoreCase = true) }
        ?: throw SourceException("DLsite 返回的作品编号与 $workNumber 不一致")
    val info = when (val raw = product.translationInfo) {
        is JsonObject -> runCatching { dlsiteLanguageJson.decodeFromJsonElement<DlsiteTranslationInfoDto>(raw) }
            .getOrDefault(DlsiteTranslationInfoDto())
        JsonNull, JsonArray(emptyList()) -> DlsiteTranslationInfoDto()
        else -> DlsiteTranslationInfoDto()
    }
    val declared = when (val raw = product.languageEditions) {
        is JsonArray -> raw.mapNotNull { item ->
            runCatching { dlsiteLanguageJson.decodeFromJsonElement<DlsiteDeclaredEditionDto>(item) }.getOrNull()
        }.mapNotNull { dto ->
            val type = dto.editionType?.trim().orEmpty()
            if (type.isNotEmpty() && !type.equals("language", ignoreCase = true)) return@mapNotNull null
            val number = AsmrOneParser.canonicalWorkNumber(dto.workno)
            if (number.isEmpty()) return@mapNotNull null
            DeclaredLanguageEdition(
                workNumber = number,
                lang = dto.lang?.trim().orEmpty(),
                label = dto.label?.trim().orEmpty(),
                displayOrder = dto.displayOrder,
            )
        }
        else -> emptyList()
    }
    return DlsiteLanguageRecord(
        workNumber = AsmrOneParser.canonicalWorkNumber(product.workno),
        title = product.workName.trim(),
        isOriginal = info.isOriginal,
        isParent = info.isParent,
        isChild = info.isChild,
        originalWorkNumber = AsmrOneParser.canonicalWorkNumber(info.originalWorkno.orEmpty()),
        parentWorkNumber = AsmrOneParser.canonicalWorkNumber(info.parentWorkno.orEmpty()),
        childWorkNumbers = info.childWorknos.map(AsmrOneParser::canonicalWorkNumber).filter(String::isNotEmpty).distinct(),
        lang = info.lang?.trim().orEmpty(),
        declaredEditions = declared,
    )
}

/** Shared resolution and grouping rules for multi-language editions across sources. */
object WorkLanguageEditions {
    private val codeToLabel = mapOf(
        "JPN" to "日本語",
        "CHI_HANS" to "简体中文",
        "CHI_HANT" to "繁體中文",
        "ENG" to "English",
        "KO_KR" to "한국어",
        "SPA" to "Español",
        "FRE" to "Français",
        "GER" to "Deutsch",
        "ITA" to "Italiano",
        "POR" to "Português",
        "IND" to "Indonesia",
        "THA" to "ไทย",
        "VIE" to "Tiếng Việt",
        "SWE" to "Svenska",
        "OTL" to "其他语言",
        "NM" to "无台词",
    )

    private val codeOrder = codeToLabel.keys.withIndex().associate { (index, code) -> code to (index + 1) }

    private val aliasToCode = mapOf(
        "jpn" to "JPN",
        "ja" to "JPN",
        "ja-jp" to "JPN",
        "ja_jp" to "JPN",
        "日本語" to "JPN",
        "日语" to "JPN",
        "日文" to "JPN",
        "japanese" to "JPN",
        "chi_hans" to "CHI_HANS",
        "zh-cn" to "CHI_HANS",
        "zh_cn" to "CHI_HANS",
        "zh-hans" to "CHI_HANS",
        "簡体中文" to "CHI_HANS",
        "简体中文" to "CHI_HANS",
        "简中" to "CHI_HANS",
        "chi_hant" to "CHI_HANT",
        "zh-tw" to "CHI_HANT",
        "zh_tw" to "CHI_HANT",
        "zh-hant" to "CHI_HANT",
        "繁体中文" to "CHI_HANT",
        "繁體中文" to "CHI_HANT",
        "繁中" to "CHI_HANT",
        "eng" to "ENG",
        "en" to "ENG",
        "en-us" to "ENG",
        "en_us" to "ENG",
        "英語" to "ENG",
        "英语" to "ENG",
        "英文" to "ENG",
        "english" to "ENG",
        "ko_kr" to "KO_KR",
        "ko-kr" to "KO_KR",
        "ko" to "KO_KR",
        "韓国語" to "KO_KR",
        "韓語" to "KO_KR",
        "韩语" to "KO_KR",
        "한국어" to "KO_KR",
        "korean" to "KO_KR",
        "spa" to "SPA",
        "スペイン語" to "SPA",
        "fre" to "FRE",
        "フランス語" to "FRE",
        "ger" to "GER",
        "ドイツ語" to "GER",
        "ita" to "ITA",
        "イタリア語" to "ITA",
        "por" to "POR",
        "ポルトガル語" to "POR",
        "ind" to "IND",
        "インドネシア語" to "IND",
        "tha" to "THA",
        "タイ語" to "THA",
        "vie" to "VIE",
        "ベトナム語" to "VIE",
        "swe" to "SWE",
        "スウェーデン語" to "SWE",
        "otl" to "OTL",
        "その他言語" to "OTL",
        "其他语言" to "OTL",
        "nm" to "NM",
        "言語不問" to "NM",
        "无台词" to "NM",
    )

    internal fun canonicalLanguageCode(raw: String): String {
        val cleaned = collapseWhitespace(raw)
        if (cleaned.isEmpty()) return ""
        aliasToCode[cleaned.lowercase(Locale.ROOT)]?.let { return it }
        if (',' in cleaned) {
            val parts = cleaned.split(',').map { canonicalLanguageCode(it) }.filter(String::isNotEmpty).distinct()
            if ("JPN" in parts) return "JPN"
            return parts.firstOrNull().orEmpty()
        }
        return cleaned.uppercase(Locale.ROOT).takeIf { it in codeToLabel }.orEmpty()
    }

    internal fun resolveOriginalWorkNumber(
        workNumber: String,
        explicitOriginalWorkNumber: String,
        parentWorkNumber: String,
        isOriginalFlag: Boolean?,
        declaredEditions: List<DeclaredLanguageEdition>,
        siblings: List<PlayableEditionCandidate>,
    ): String {
        val explicit = AsmrOneParser.canonicalWorkNumber(explicitOriginalWorkNumber)
        if (explicit.isNotEmpty()) return explicit

        if (isOriginalFlag == false) {
            val siblingOriginal = siblings.firstOrNull { it.isOriginal }
                ?.let { AsmrOneParser.canonicalWorkNumber(it.workNumber) }
                .orEmpty()
            if (siblingOriginal.isNotEmpty()) return siblingOriginal
        }

        val canonicalSelf = AsmrOneParser.canonicalWorkNumber(workNumber)
        val canonicalParent = AsmrOneParser.canonicalWorkNumber(parentWorkNumber)
        val orderedDeclared = declaredEditions
            .filter { it.workNumber.isNotEmpty() }
            .sortedBy { it.displayOrder ?: Int.MAX_VALUE }
            .distinctBy { it.workNumber }
        val declaredNumbers = orderedDeclared.mapTo(mutableSetOf()) { it.workNumber }
        if (orderedDeclared.size >= 2 &&
            (canonicalSelf in declaredNumbers || canonicalParent in declaredNumbers || siblings.isNotEmpty())
        ) {
            return orderedDeclared.first().workNumber
        }

        if (siblings.isNotEmpty()) {
            val allOriginals = buildList {
                if (isOriginalFlag == true && canonicalSelf.isNotEmpty()) add(canonicalSelf to "JPN")
                siblings.filter { it.isOriginal }.forEach { sibling ->
                    val number = AsmrOneParser.canonicalWorkNumber(sibling.workNumber)
                    if (number.isNotEmpty()) add(number to canonicalLanguageCode(sibling.lang.ifBlank { sibling.label }))
                }
            }
            allOriginals.firstOrNull { it.second == "JPN" }?.first?.let { return it }
            allOriginals.firstOrNull()?.first?.let { return it }
        }
        return ""
    }

    internal fun buildLanguageInfo(
        current: PlayableEditionCandidate,
        explicitOriginalWorkNumber: String = "",
        isOriginalFlag: Boolean? = null,
        declaredEditions: List<DeclaredLanguageEdition> = emptyList(),
        siblings: List<PlayableEditionCandidate> = emptyList(),
    ): WorkLanguageInfo {
        val rootWorkNumber = resolveOriginalWorkNumber(
            workNumber = current.workNumber,
            explicitOriginalWorkNumber = explicitOriginalWorkNumber,
            parentWorkNumber = current.parentWorkNumber,
            isOriginalFlag = isOriginalFlag,
            declaredEditions = declaredEditions,
            siblings = siblings,
        )
        val candidates = (listOf(current) + siblings)
            .filter { it.ref.source == current.ref.source && it.ref.id.isNotBlank() }
            .distinctBy { it.ref.key }
        if (candidates.size < 2) {
            return WorkLanguageInfo(originalWorkNumber = rootWorkNumber, languageEditions = emptyList())
        }

        val declaredByWorkNo = declaredEditions.associateBy { it.workNumber }
        val declaredByLang = LinkedHashMap<String, DeclaredLanguageEdition>()
        for (declared in declaredEditions.sortedBy { it.displayOrder ?: Int.MAX_VALUE }) {
            val code = canonicalLanguageCode(declared.lang.ifBlank { declared.label })
            if (code.isNotEmpty()) declaredByLang.putIfAbsent(code, declared)
        }

        data class RankedEdition(
            val edition: LanguageEdition,
            val displayOrder: Int,
            val langRank: Int,
        )

        val ranked = candidates.map { candidate ->
            val workNo = AsmrOneParser.canonicalWorkNumber(candidate.workNumber)
            val parentNo = AsmrOneParser.canonicalWorkNumber(candidate.parentWorkNumber)
            val exactDeclared = declaredByWorkNo[workNo] ?: declaredByWorkNo[parentNo]
            val isOriginal = if (rootWorkNumber.isNotEmpty()) {
                workNo.isNotEmpty() && workNo == rootWorkNumber
            } else {
                candidate.isOriginal
            }
            val candidateCode = canonicalLanguageCode(
                exactDeclared?.lang?.takeIf(String::isNotEmpty)
                    ?: candidate.lang.ifBlank { candidate.label },
            ).ifEmpty { if (isOriginal) "JPN" else "" }
            val fallbackDeclared = if (exactDeclared == null && candidateCode.isNotEmpty()) {
                declaredByLang[candidateCode]
            } else null
            val chosenLabel = resolveDisplayLabel(
                code = candidateCode,
                declaredLabel = exactDeclared?.label.orEmpty(),
                candidateLabel = candidate.label.ifBlank { candidate.lang },
                isOriginal = isOriginal,
            )
            val displayOrder = exactDeclared?.displayOrder
                ?: fallbackDeclared?.displayOrder
                ?: Int.MAX_VALUE
            RankedEdition(
                edition = LanguageEdition(
                    ref = candidate.ref,
                    lang = candidateCode,
                    label = chosenLabel,
                    workNumber = workNo,
                    title = candidate.title,
                    isOriginal = isOriginal,
                ),
                displayOrder = displayOrder,
                langRank = codeOrder[candidateCode] ?: Int.MAX_VALUE,
            )
        }.sortedWith(
            compareByDescending<RankedEdition> { it.edition.isOriginal }
                .thenBy { it.displayOrder }
                .thenBy { it.langRank }
                .thenBy { it.edition.workNumber }
                .thenBy { it.edition.ref.id },
        )

        val editions = disambiguateLabels(ranked.map { it.edition })
        return WorkLanguageInfo(originalWorkNumber = rootWorkNumber, languageEditions = editions)
    }

    /** Preserves known sibling editions when navigating between editions of the same work. */
    fun mergeSummary(target: WorkSummary, reference: WorkSummary?): WorkSummary {
        if (reference == null || reference.ref.source != target.ref.source) return target
        val sameGroup = isSameWorkGroup(target, reference)
        if (!sameGroup) return target

        val root = AsmrOneParser.canonicalWorkNumber(target.originalWorkNumber)
            .ifEmpty { AsmrOneParser.canonicalWorkNumber(reference.originalWorkNumber) }
        val combined = LinkedHashMap<String, LanguageEdition>()
        for (edition in reference.languageEditions + target.languageEditions) {
            if (edition.ref.source != target.ref.source) continue
            val existing = combined[edition.ref.key]
            combined[edition.ref.key] = if (existing == null) edition else mergeEditionEntry(existing, edition)
        }
        val mergedList = if (combined.size >= 2) {
            combined.values.map { edition ->
                if (edition.ref.key == target.ref.key && target.title.isNotBlank() && edition.title.isBlank()) {
                    edition.copy(title = target.title)
                } else edition
            }
        } else emptyList()

        if (root == target.originalWorkNumber && mergedList == target.languageEditions) return target
        return target.copy(originalWorkNumber = root, languageEditions = mergedList)
    }

    /** Collapses sibling language editions on the same browse/search page onto the primary edition card. */
    fun mergeCatalogWorks(works: List<WorkSummary>): List<WorkSummary> {
        if (works.size < 2) return works
        val knownRoots = works.mapNotNullTo(mutableSetOf()) { work ->
            AsmrOneParser.canonicalWorkNumber(work.originalWorkNumber)
                .takeIf(String::isNotEmpty)
                ?.let { work.ref.source to it }
        }
        val refToGroup = HashMap<String, String>()
        for (work in works) {
            val explicitRoot = AsmrOneParser.canonicalWorkNumber(work.originalWorkNumber)
            val selfWorkNo = AsmrOneParser.canonicalWorkNumber(work.workNumber)
            val root = when {
                explicitRoot.isNotEmpty() -> explicitRoot
                selfWorkNo.isNotEmpty() && (work.ref.source to selfWorkNo) in knownRoots -> selfWorkNo
                else -> ""
            }
            if (root.isNotEmpty()) {
                val groupId = "${work.ref.source.name}:$root"
                refToGroup[work.ref.key] = groupId
                work.languageEditions.forEach { edition ->
                    if (edition.ref.source == work.ref.source) refToGroup.putIfAbsent(edition.ref.key, groupId)
                }
            }
        }
        if (refToGroup.isEmpty()) return works

        val groupedMembers = LinkedHashMap<String, MutableList<WorkSummary>>()
        for (work in works) {
            val groupId = refToGroup[work.ref.key] ?: continue
            groupedMembers.getOrPut(groupId) { mutableListOf() }.add(work)
        }
        if (groupedMembers.values.none { it.size >= 2 }) return works

        val emittedGroups = HashSet<String>()
        val result = ArrayList<WorkSummary>(works.size)
        for (work in works) {
            val groupId = refToGroup[work.ref.key]
            if (groupId == null) {
                result += work
                continue
            }
            val members = groupedMembers[groupId]
            if (members == null || members.size < 2) {
                result += work
                continue
            }
            if (!emittedGroups.add(groupId)) continue
            result += mergeGroupMembers(members, groupId.substringAfter(':'))
        }
        return result
    }

    private fun mergeGroupMembers(members: List<WorkSummary>, rootWorkNumber: String): WorkSummary {
        val primary = members.firstOrNull {
            AsmrOneParser.canonicalWorkNumber(it.workNumber) == rootWorkNumber
        } ?: members.firstOrNull { work ->
            work.languageEditions.firstOrNull { it.ref.key == work.ref.key }?.isOriginal == true
        } ?: members.first()

        val combined = LinkedHashMap<String, LanguageEdition>()
        for (member in listOf(primary) + members) {
            for (edition in member.languageEditions) {
                if (edition.ref.source != primary.ref.source) continue
                val existing = combined[edition.ref.key]
                combined[edition.ref.key] = if (existing == null) edition else mergeEditionEntry(existing, edition)
            }
        }
        for (member in members) {
            if (member.ref.key !in combined) {
                val memberNo = AsmrOneParser.canonicalWorkNumber(member.workNumber)
                val isOrig = memberNo.isNotEmpty() && memberNo == rootWorkNumber
                val code = if (isOrig) "JPN" else ""
                combined[member.ref.key] = LanguageEdition(
                    ref = member.ref,
                    lang = code,
                    label = codeToLabel[code] ?: memberNo.ifEmpty { member.title },
                    workNumber = memberNo,
                    title = member.title,
                    isOriginal = isOrig,
                )
            }
        }
        val ordered = combined.values.sortedWith(
            compareByDescending<LanguageEdition> { it.isOriginal }
                .thenBy { codeOrder[it.lang] ?: Int.MAX_VALUE }
                .thenBy { it.workNumber }
                .thenBy { it.ref.id },
        )
        return primary.copy(
            originalWorkNumber = rootWorkNumber,
            languageEditions = disambiguateLabels(ordered),
        )
    }

    private fun isSameWorkGroup(a: WorkSummary, b: WorkSummary): Boolean {
        if (a.ref.key == b.ref.key) return true
        if (a.languageEditions.any { it.ref.key == b.ref.key } ||
            b.languageEditions.any { it.ref.key == a.ref.key }
        ) return true
        val rootA = AsmrOneParser.canonicalWorkNumber(a.originalWorkNumber)
        val rootB = AsmrOneParser.canonicalWorkNumber(b.originalWorkNumber)
        if (rootA.isNotEmpty() && rootA == rootB) return true
        if (rootA.isNotEmpty() && rootA == AsmrOneParser.canonicalWorkNumber(b.workNumber)) return true
        if (rootB.isNotEmpty() && rootB == AsmrOneParser.canonicalWorkNumber(a.workNumber)) return true
        return false
    }

    private fun mergeEditionEntry(first: LanguageEdition, second: LanguageEdition): LanguageEdition = first.copy(
        lang = first.lang.ifEmpty { second.lang },
        label = first.label.ifEmpty { second.label },
        workNumber = first.workNumber.ifEmpty { second.workNumber },
        title = first.title.ifEmpty { second.title },
        isOriginal = first.isOriginal || second.isOriginal,
    )

    private fun resolveDisplayLabel(
        code: String,
        declaredLabel: String,
        candidateLabel: String,
        isOriginal: Boolean,
    ): String {
        val cleanDeclared = collapseWhitespace(declaredLabel)
        if (cleanDeclared.isNotEmpty()) {
            val genericCode = aliasToCode[cleanDeclared.lowercase(Locale.ROOT)]
            return if (genericCode != null) codeToLabel.getValue(genericCode) else cleanDeclared
        }
        val cleanCandidate = collapseWhitespace(candidateLabel)
        if (cleanCandidate.isNotEmpty()) {
            val genericCode = aliasToCode[cleanCandidate.lowercase(Locale.ROOT)]
            if (genericCode != null) return codeToLabel.getValue(genericCode)
            if (code in codeToLabel) return codeToLabel.getValue(code)
            return cleanCandidate
        }
        if (code in codeToLabel) return codeToLabel.getValue(code)
        return if (isOriginal) "日本語" else "其他版本"
    }

    private fun disambiguateLabels(editions: List<LanguageEdition>): List<LanguageEdition> {
        val counts = editions.groupingBy { it.label }.eachCount()
        if (counts.values.all { it <= 1 }) return editions
        return editions.map { edition ->
            if ((counts[edition.label] ?: 0) <= 1) edition
            else {
                val suffix = edition.workNumber.ifBlank { edition.ref.id }
                edition.copy(label = "${edition.label} · $suffix")
            }
        }
    }

    private fun collapseWhitespace(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return ""
        val builder = StringBuilder(trimmed.length)
        var previousSpace = false
        for (char in trimmed) {
            if (char.isWhitespace() || char == '\u3000') {
                if (!previousSpace) {
                    builder.append(' ')
                    previousSpace = true
                }
            } else {
                builder.append(char)
                previousSpace = false
            }
        }
        return builder.toString().trim()
    }
}
