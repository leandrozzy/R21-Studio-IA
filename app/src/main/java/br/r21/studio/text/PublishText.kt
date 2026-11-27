package br.r21.studio.text

import br.r21.studio.domain.Modality

data class PublishInput(
    val modality: Modality, val sportName: String, val number: String, val club: String, val socials: List<String>,
    val eventKind: String = "", // só se informado/confirmado pelo usuário
    val ageOrExtra: String = "",
)

data class PublishPack(val titles: List<String>, val descriptions: List<String>, val tags: List<String>, val instagram: String, val promo: String) {
    fun asText(): String = buildString {
        appendLine("TÍTULOS"); titles.forEachIndexed { i, t -> appendLine("${i + 1}. $t") }
        appendLine(); appendLine("DESCRIÇÕES"); descriptions.forEachIndexed { i, t -> appendLine("${i + 1}. $t"); appendLine() }
        appendLine("TAGS"); appendLine(tags.joinToString(", "))
        appendLine(); appendLine("LEGENDA INSTAGRAM"); appendLine(instagram)
        appendLine(); appendLine("DIVULGAÇÃO"); appendLine(promo)
    }
}

/** Gerador local por regras/templates. Não inventa lances, resultados ou dados: usa só o que foi informado. */
object PublishText {
    private val emojis = listOf("⚽", "🔥", "💪", "🚀")

    fun generate(i: PublishInput): PublishPack {
        val name = i.sportName.ifBlank { "Atleta" }
        val mod = when (i.modality) { Modality.FUTSAL -> "Futsal"; Modality.CAMPO -> "Futebol de campo"; Modality.TREINO -> "Treino específico"; Modality.PERSONALIZADO -> "Futebol" }
        val keyword = i.eventKind.ifBlank { mod }
        val num = if (i.number.isNotBlank()) " #${i.number.removePrefix("#")}" else ""
        val club = i.club

        val rawTitles = listOf(
            "$keyword: $name$num em ação ${emojis[0]}${emojis[1]}",
            "$keyword com $name — acompanhe a evolução ${emojis[0]}${emojis[2]}",
            "$keyword em destaque: $name$num ${emojis[1]}${emojis[3]}",
        )
        val titles = rawTitles.map { clamp(it, 90) }

        val where = if (club.isNotBlank()) " Representando $club." else ""
        val ev = if (i.eventKind.isNotBlank()) "Lance: ${i.eventKind.lowercase()}." else ""
        val handles = i.socials.filter { it.isNotBlank() }
        val follow = if (handles.isNotEmpty()) " Siga: ${handles.joinToString(" | ")}." else ""
        val tagBase = listOf(name.replace(" ", ""), "R21", mod.replace(" ", ""), "futebolbase", "evolucao", "treino")
        val np = if (i.number.isNotBlank()) " (${i.number.removePrefix("#")})" else ""
        val d = listOf(
            "$name$np em ação.$where $ev$follow\n#${tagBase[0]} #${tagBase[2]}",
            "Mais um registro da evolução de $name.$where $ev$follow\n#${tagBase[1]} #${tagBase[4]}",
            "Confira $name$np em $mod.$where $ev$follow\n#${tagBase[3]} #${tagBase[5]}",
        ).map { it.replace("  ", " ").replace(" \n", "\n") }

        val tags = (listOf(name, "R21", mod, keyword, "futebol", "futsal", "treino", "evolução", "categoria de base", "jogador", "highlights", "esporte") + (if (club.isNotBlank()) listOf(club) else emptyList()))
            .map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(12)

        val insta = "$name$num ${emojis[0]}${emojis[1]}\n$ev$where\n${handles.joinToString(" ")}\n#${tagBase[0]} #${tagBase[1]} #${tagBase[2]} #${tagBase[3]}".replace("\n\n", "\n").trim()
        val promo = "Acompanhe a evolução de $name$num.$where${if (handles.isNotEmpty()) " Nos siga: ${handles.joinToString(" | ")}." else ""}"
        return PublishPack(titles, d, tags, insta, promo)
    }

    private fun clamp(s: String, n: Int): String = if (s.length <= n) s else s.take(n - 1).trimEnd() + "…"
}
