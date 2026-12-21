package xyz.damt.eqho.script

internal object ScriptTables {
    private fun alphabet(keys: String, values: String): Map<Char, String> {
        val letters = values.split(' ')
        require(keys.length == letters.size)
        return keys.toList().zip(letters).toMap()
    }

    val mkCasual = alphabet(
        "абвгдѓежзѕијклљмнњопрстќуфхцчџш",
        "a b v g d gj e zh z dz i j k l lj m n nj o p r s t kj u f h c ch dzh sh"
    )
    val mkOfficial = alphabet(
        "абвгдѓежзѕијклљмнњопрстќуфхцчџш",
        "a b v g d ǵ e ž z dz i j k l lj m n nj o p r s t ḱ u f h c č dž š"
    )
    val srLatin = alphabet(
        "абвгдђежзијклљмнњопрстћуфхцчџш",
        "a b v g d đ e ž z i j k l lj m n nj o p r s t ć u f h c č dž š"
    )
    val ruCasual = alphabet(
        "абвгдеёжзийклмнопрстуфхцчшщъыьэюя",
        "a b v g d e yo zh z i y k l m n o p r s t u f kh ts ch sh shch  y  e yu ya"
    )
    val ruIso = alphabet(
        "абвгдеёжзийклмнопрстуфхцчшщъыьэюя",
        "a b v g d e ë ž z i j k l m n o p r s t u f h c č š ŝ ʺ y ʹ è û â"
    )
    val ukCasual = alphabet(
        "абвгґдеєжзиіїйклмнопрстуфхцчшщьюя",
        "a b v h g d e ye zh z y i yi y k l m n o p r s t u f kh ts ch sh shch  yu ya"
    )
    val ukIso = alphabet(
        "абвгґдеєжзиіїйклмнопрстуфхцчшщьюя",
        "a b v h g d e je ž z y i ji j k l m n o p r s t u f ch c č š šč ʹ ju ja"
    )
    val bgCasual = alphabet(
        "абвгдежзийклмнопрстуфхцчшщъьюя",
        "a b v g d e zh z i y k l m n o p r s t u f h ts ch sh sht a y yu ya"
    )
    val bgIso = alphabet(
        "абвгдежзийклмнопрстуфхцчшщъьюя",
        "a b v g d e ž z i j k l m n o p r s t u f h c č š št ă j ju ja"
    )
    val greeklish = alphabet(
        "αβγδεζηθικλμνξοπρστυφχψω",
        "a v g d e z i th i k l m n ks o p r s t u f ch ps o"
    )
    val elot = greeklish + mapOf('ξ' to "x", 'υ' to "y")
}
