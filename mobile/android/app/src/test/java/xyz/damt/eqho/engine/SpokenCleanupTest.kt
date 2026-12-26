package xyz.damt.eqho.engine

import org.junit.Assert.assertEquals
import org.junit.Test

class SpokenCleanupTest {

    private fun check(language: String, said: String, wanted: String) {
        val clean = SpokenCleanup.clean(said, language)
        assertEquals("$language: $said", wanted, clean)
        assertEquals("$language twice: $said", wanted, SpokenCleanup.clean(clean, language))
    }

    @Test
    fun everyLanguageLosesItsFillersAndRepeats() {
        check("en", "Um, I I think the, uh, the meeting is on Tuesday.", "I think the meeting is on Tuesday.")
        check("de", "Ähm, ich ich glaube, das ist, äh, für für dich.", "Ich glaube, das ist, für dich.")
        check("it", "Ehm, io io penso che il il treno, uhm, parte alle nove.", "Io penso che il treno, parte alle nove.")
        check("es", "Ehm, yo yo creo que el el tren sale, mmm, a las nueve.", "Yo creo que el tren sale, a las nueve.")
        check("pt", "Hum, eu eu acho que o o comboio sai às nove.", "Eu acho que o comboio sai às nove.")
        check("fr", "Euh, je je pense que le le train part, euh, à neuf heures.", "Je pense que le train part, à neuf heures.")
        check("nl", "Uh, ik ik denk dat de de trein, ehm, om negen uur gaat.", "Ik denk dat de trein, om negen uur gaat.")
        check("pl", "Yyy, ja ja myślę, że że pociąg, eee, odjeżdża o dziewiątej.", "Ja myślę, że pociąg, odjeżdża o dziewiątej.")
        check("cs", "Ehm, já já myslím, že že vlak jede na na jih.", "Já myslím, že vlak jede na jih.")
        check("sk", "Ehm, ja ja myslím, že že vlak ide na na juh.", "Ja myslím, že vlak ide na juh.")
        check("hr", "Hm, ja ja mislim da vlak, eee, ide u u Split.", "Ja mislim da vlak, ide u Split.")
        check("ro", "Ăă, eu eu cred că că trenul pleacă, îîî, la nouă.", "Eu cred că trenul pleacă, la nouă.")
        check("fi", "Öö, minä minä luulen, että että juna, öhm, lähtee yhdeksältä.", "Minä luulen, että juna, lähtee yhdeksältä.")
        check("ru", "Эм, я я думаю, поезд, ээ, идёт в в Москву.", "Я думаю, поезд, идёт в Москву.")
        check("uk", "Гм, я я думаю, що потяг, еее, їде в в Київ.", "Я думаю, що потяг, їде в Київ.")
        check("bg", "Ъъъ, аз аз мисля, че че влакът, ъм, пътува за за София.", "Аз мисля, че влакът, пътува за София.")
        check("mk", "Ъъм, јас јас мислам дека дека возот, хм, оди во во Скопје.", "Јас мислам дека возот, оди во Скопје.")
        check("sr", "Hm, ja ja mislim da voz, ehm, ide u u Beograd.", "Ja mislim da voz, ide u Beograd.")
        check("sr", "Хм, ја ја мислим да воз, ъм, иде у у Београд.", "Ја мислим да воз, иде у Београд.")
        check("sl", "Ehm, jaz jaz mislim, da vlak, eem, pelje v v Ljubljano.", "Jaz mislim, da vlak, pelje v Ljubljano.")
        check("lt", "Ėė, mes mes manome, kad kad traukinys, hm, važiuoja į į Vilnių.", "Mes manome, kad traukinys, važiuoja į Vilnių.")
        check("lv", "Ēē, es es domāju, ka ka vilciens, hm, brauc uz uz Rīgu.", "Es domāju, ka vilciens, brauc uz Rīgu.")
        check("tr", "Iıı, ben ben trenin, eee, dokuzda kalktığını düşünüyorum.", "Ben trenin, dokuzda kalktığını düşünüyorum.")
        check("tr", "Hımm, istersen yarın gidelim.", "İstersen yarın gidelim.")
        check("hu", "Ööö, én én azt hiszem, hogy a a vonat, őő, kilenckor indul.", "Én azt hiszem, hogy a vonat, kilenckor indul.")
        check("et", "Eee, ma ma arvan, et et rong, õõ, väljub kell üheksa.", "Ma arvan, et rong, väljub kell üheksa.")
        check("sq", "Ëëë, unë unë mendoj që treni, ëmm, niset në në orën nëntë.", "Unë mendoj që treni, niset në orën nëntë.")
        check("bs", "Ehm, ja ja mislim da voz, uhm, kreće u u devet.", "Ja mislim da voz, kreće u devet.")
        check("az", "Iıı, mən mən düşünürəm ki, əəə, qatar doqquzda gedir.", "Mən düşünürəm ki, qatar doqquzda gedir.")
        check("fa", "امم، من من فکر می‌کنم که که قطار ساعت نه حرکت می‌کند.", "من فکر می‌کنم که قطار ساعت نه حرکت می‌کند.")
        check("ur", "اممم، مجھے لگتا ہے کہ کہ ٹرین نو بجے جاتی ہے۔", "مجھے لگتا ہے کہ ٹرین نو بجے جاتی ہے۔")
        check("th", "เอ่อ ฉันคิดว่ารถไฟออกเก้าโมง", "ฉันคิดว่ารถไฟออกเก้าโมง")
        check("lo", "ເອີ່ ຂ້ອຍຄິດວ່າລົດໄຟອອກເກົ້າໂມງ", "ຂ້ອຍຄິດວ່າລົດໄຟອອກເກົ້າໂມງ")
    }

    @Test
    fun aFillerInOneLanguageIsAWordInAnother() {
        check("pt", "Um amigo tem um carro.", "Um amigo tem um carro.")
        check("nl", "Er is er nog een.", "Er is er nog een.")
        check("de", "Er kommt wie eh und je.", "Er kommt wie eh und je.")
        check("pt", "Moro em Lisboa.", "Moro em Lisboa.")
        check("bg", "Това е добре.", "Това е добре.")
        check("fi", "Harrastan mm. tähtitiedettä.", "Harrastan mm. tähtitiedettä.")
        check("en", "The screw is 5 mm long.", "The screw is 5 mm long.")
        check("ru", "Давление 702 мм.", "Давление 702 мм.")
        check("en", "They took him to the ER.", "They took him to the ER.")
        check("en", "Uh-huh, that works.", "Uh-huh, that works.")
        check("ru", "Он родился в 100 году до н.э. в Риме.", "Он родился в 100 году до н.э. в Риме.")
        check("ru", "Гласные: у, э, я.", "Гласные: у, э, я.")
        check("ru", "Это буква э в слове.", "Это буква э в слове.")
        check("ru", "Я, э, думаю.", "Я, думаю.")
        check("tr", "II. Dünya Savaşı 1945'te bitti.", "II. Dünya Savaşı 1945'te bitti.")
        check("tr", "III. Selim ve II. Mahmud.", "III. Selim ve II. Mahmud.")
    }

    @Test
    fun correctDoublesStay() {
        check("de", "Die Leute, die die Regeln kennen.", "Die Leute, die die Regeln kennen.")
        check("de", "Hier stehe ich, ich kann nicht anders.", "Hier stehe ich, ich kann nicht anders.")
        check("fr", "Nous nous levons, vous vous levez.", "Nous nous levons, vous vous levez.")
        check("nl", "Als je je best doet.", "Als je je best doet.")
        check("nl", "Een schilderij van Van Gogh.", "Een schilderij van Van Gogh.")
        check("cs", "Pojď se se mnou projít.", "Pojď se se mnou projít.")
        check("cs", "Jaký je rozdíl mezi A a B?", "Jaký je rozdíl mezi A a B?")
        check("hr", "Sretan sam kad sam sam.", "Sretan sam kad sam sam.")
        check("en", "He had gone to to get it, and that that was it was very very good.", "He had gone to to get it, and that that was it was very very good.")
        check("it", "Ne ha vista una una volta.", "Ne ha vista una una volta.")
        check("pt", "Você tem um um pouco maior?", "Você tem um um pouco maior?")
        check("fr", "J'en ai vu une une fois.", "J'en ai vu une une fois.")
        check("de", "Ein ein Jahr altes Kind.", "Ein ein Jahr altes Kind.")
        check("pl", "Eee tam! To nieważne.", "Eee tam! To nieważne.")
        check("es", "El tren para para que suban.", "El tren para para que suban.")
        check("pt", "Li a obra de de Saussure.", "Li a obra de de Saussure.")
        check("lt", "Tai ne aš, aš prisiekiu!", "Tai ne aš, aš prisiekiu!")
        check("tr", "O benim benim!", "O benim benim!")
    }

    @Test
    fun sentencesStayWellFormed() {
        check("en", "Um. I think so.", "I think so.")
        check("en", "I think so, um.", "I think so.")
        check("en", "I think so um", "I think so")
        check("en", "Well, um... An orangutan, I guess.", "Well... An orangutan, I guess.")
        check("en", "It is um... difficult.", "It is difficult.")
        check("en", "Yes, um, uh, the the the the plan.", "Yes, the plan.")
        check("en", "I went home. Uh, then I slept.", "I went home. Then I slept.")
        check("en", "I, I mean it.", "I mean it.")
        check("en", "Um.", "")
        check("en", "Hmm?", "Hmm?")
        check("en", "First line\nuh, second line", "First line\nsecond line")
        check("en", "", "")
    }

    @Test
    fun anUnknownLanguageOnlyLosesHumming() {
        check("ja", "Hmm, um the the", "Um the the")
        check("auto", "Mmm, die die Regel", "Die die Regel")
        check("en-US", "Um, yes.", "Yes.")
    }
}
