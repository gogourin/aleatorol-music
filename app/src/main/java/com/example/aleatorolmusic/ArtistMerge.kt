package com.example.aleatorolmusic
/*
作者の「同一人物かもしれない組」を探す。
統合はせず、候補を出すだけ
*/
private val parenRegex = Regex("^(.*?)\\s*[(（]([^()（）]*)[)）]\\s*$")

private fun nameParts(n: ArtistName): Set<String> {
    val s = mutableSetOf(n.normName)
    parenRegex.find(n.name)?.let { m ->
        s += normalizeName(m.groupValues[1])
        s += normalizeName(m.groupValues[2])
    }
    s.remove("")
    return s
}

fun mergeCandidates(all: List<ArtistName>): List<Pair<ArtistName, ArtistName>> {
    val index = HashMap<String, MutableList<ArtistName>>()
    all.forEach { a -> nameParts(a).forEach { index.getOrPut(it) { mutableListOf() } += a } }

    val seen = HashSet<Set<Long>>()
    val result = mutableListOf<Pair<ArtistName, ArtistName>>()
    for (list in index.values) {
        if (list.size < 2) continue
        for (i in list.indices) for (j in i + 1 until list.size) {
            val a = list[i]
            val b = list[j]
            if (a.artistId != b.artistId && seen.add(setOf(a.artistId, b.artistId))) {
                result += a to b
            }
        }
    }
    return result
}