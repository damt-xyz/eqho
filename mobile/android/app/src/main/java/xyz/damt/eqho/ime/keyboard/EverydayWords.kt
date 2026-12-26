package xyz.damt.eqho.ime.keyboard

// Original, manually selected common words. Order also sets completion priority.
// Keep these independent of the much wider vocabulary used to recognize valid spellings.
internal val everydayWords = mapOf(
    "en" to """
        amazing awesome absolutely alright agree almost already another anything appointment appreciate arrived
        arriving available away afternoon airport around answer anytime actually always anyone apartment
        beautiful birthday breakfast bring business believe better before busy brother bought booking booked
        coffee congratulations coming computer complete contact conversation continue current course change check
        children close closed class company customer calendar correct confirmed convenient cooking couldn’t
        dinner delivery different drive driving doctor details decision discussion during definitely download email
        evening enjoy enough everyone everything example excited exactly excellent early easier family fantastic
        feeling finished finally found forgot forward friday friends favorite favourite follow flight fine free
        getting great going goodbye guess grocery group gorgeous happens happy having helpful hopefully hours
        holiday hospital house important information interested interesting internet invitation invited instead
        joining journey just keep kitchen kind know leaving leave later little looking location longer lovely
        lunch learning listen living local love meeting minutes monday morning movie music moment messages
        money maybe making missed missing month number nearby needed nothing noticed office online order
        outside overnight other okay open parents party payment people perfect pictures please possible problem
        probably project question ready really remember reminder restaurant right received reply regards request
        running saturday school second seeing sending shopping should sister someone something sometimes
        sorry speaking special starting station still sunday support sure sounds soon safely schedule service
        tomorrow tonight together thursday tuesday thinking things thank thanks talking taking travel trying
        train traffic today understand update usually until very visit waiting weekend wednesday welcome
        wonderful weather working writing yesterday yourself you're we're we'll don't can't let's that's
    """,
    "mk" to """
        здравје здрави здравјето
        поздрави поздравувам благодарам благодарност фала молам извини извинете честитки среќно среќен
        среќна роденден одлично совршено супер убав прекрасно добредојде добро добри добра вечерва
        утрово попладне подоцна наскоро веднаш вчера задутре денеска недела понеделник вторник среда
        четврток петок сабота викенд месец година следната следниот после пред потоа време минути
        часот часови рано доцна точен состанок средба договор договорено план работа работам дома
        училиште факултет канцеларија семејство пријатели пријател деца мама тато брат сестра заедно
        кафе ручек вечера појадок храна вода леб нешто ништо многу малку повеќе помалку доволно
        продавница пазар центар град автобус станица такси улица адреса локација патувам доаѓам
        дојдам дојдеш стигнав стигнам чекам одам одиме тргнав патуваме слободен слободна удобно
        пишувам пишам јавам јави телефон порака пораки одговор прашање испрати испратам слика
        слики информации помош треба можам можеш можеме може сигурно секако навистина веројатно
        точно разбирам знам мислам верувам сакаш сакаме имаш имаме немам имате секогаш повторно
        сите секој тука таму каде зошто дали колку затоа биде бидејќи исто така друго уште
        убаво убавина љубов среќа сонце дожд музика филм книга купам важно потребно подготвен
    """,
    "sl" to """
        živjo pozdravljeni pozdravljena pozdravi najlepša najlepše hvala prosim oprosti oprostite čestitke
        odlično čudovito lepo super srečno sreča veselje vesel vesela rojstni praznik praznike vikend
        ponedeljek torek sreda četrtek petek sobota nedelja teden mesec leto včeraj pojutrišnjem zjutraj
        dopoldne popoldne zvečer nocoj kasneje kmalu takoj potem prej zgodaj pozno vedno včasih spet
        ura minut minute časa jutrišnjem sestanek načrt dogovorjeno dogovor služba službi delam delo
        pisarna doma domov hiša stanovanje šola šoli družina otroci prijatelji skupaj mama brat sestra
        kava kavo kosilo večerja večerjo zajtrk hrana voda trgovina mesto postaja avtobus vlak cesta
        naslov lokacija pridem prihajam prišel prišla gremo greš grem čakam čez malo nazaj tukaj tam
        vidimo slišimo dobimo pošljem pošlji napišem pokličem telefon številka sporočilo sporočila odgovor
        vprašanje pomoč informacije slika slike povezava zanimivo pomembno možno mogoče zagotovo seveda
        resnično gotovo mislim razumem vem želim rad rada imam imamo nisem bomo lahko moraš potrebujem
        še tudi zdaj ker če zakaj kje koliko nekaj nekajkrat danes vse vsi vsaj dovolj veliko
         bolj samo enkrat prvi zadnji naslednji sonce dež vreme glasba film knjiga ljubezen
    """,
    "de" to """
        vielen dankeschön herzlich willkommen wunderschönen liebe grüße wünsche alles beste geburtstag
        entschuldigung natürlich vielleicht wirklich sicher leider gerne bitte ungefähr
        später gleich bald jetzt gestern übermorgen abend vormittag nachmittag montag dienstag mittwoch
        donnerstag freitag samstag sonntag woche wochenende monat jahr stunde minuten termin treffen
        arbeit büro schule familie freunde kinder zuhause hause essen frühstück mittagessen kaffee wasser
        bahnhof zug unterwegs kommen komme gehen fahren warten freue sehen hören schreiben schicken
        nachricht telefon nummer frage antwort informationen hilfe brauchen müssen können möchten wissen
        denke glaube finde machen haben werden sind bist etwas zusammen wieder immer manchmal schon
        ziemlich schön wichtig richtig gut besser super perfekt einfach möglich zeit wetter
    """,
    "it" to """
        buongiorno buonanotte saluti benvenuto auguri compleanno scusa scusami prego grazie davvero
        mille certo sicuramente credo penso possibile forse già adesso ora prima dopo presto tardi
        ieri dopodomani mattina pomeriggio sera lunedì martedì mercoledì giovedì venerdì sabato domenica
        settimana mese anno minuti tempo appuntamento incontro lavoro ufficio scuola casa famiglia amici
        insieme colazione pranzo cena caffè acqua stazione treno arrivo arrivato aspetto vado andare
        possiamo posso vorrei sapere vedere fare sentiamo vediamo scrivo mando telefono messaggio risposta
        domanda aiuto informazioni numero foto bello bella ottimo perfetto tutto tutti anche ancora
        questo questa quello quando come dove perché qualcosa niente tanto meglio veramente importante
    """,
    "es" to """
        buenas saludos bienvenido muchas gracias favor perdón disculpa felicidades cumpleaños claro
        seguro quizás también tampoco todavía siempre ahora antes después pronto tarde temprano ayer
        mañana noche lunes martes miércoles jueves viernes sábado domingo semana mes año tiempo minutos
        reunión cita trabajo oficina escuela casa familia amigos juntos desayuno comida cena café agua
        tienda estación tren camino llego llegando vamos puedo podemos quiero gustaría saber hacer ver
        esperar tengo tienes estamos hablamos vemos llamo envío mensaje teléfono número respuesta
        pregunta ayuda información foto bonito bonita genial perfecto excelente bueno mejor todo todos
        algo nada mucho poco aquí allí porque dónde cuándo quién cuánto esta esto para entonces realmente
    """,
    "pt" to """
        olá obrigada obrigado favor desculpa desculpe parabéns aniversário abraço prazer claro certeza
        talvez também sempre ainda agora antes depois logo cedo tarde ontem amanhã manhã segunda terça
        quarta quinta sexta sábado domingo semana mês ano tempo minutos horas reunião trabalho escritório
        escola casa família amigos juntos almoço jantar café água loja estação caminho chego chegando
        vamos posso podemos quero gostaria saber fazer esperar estou tenho temos você vocês gente falar
        enviar mensagem telefone número resposta pergunta ajuda informação foto bonito bonita ótimo
        perfeito excelente melhor tudo todos alguma coisa nada muito pouco aqui onde quando quem quanto
        porque então mesmo está para com mais bem feliz saudades combinado preciso consigo hoje
    """,
    "ru" to """
        здравствуйте привет добрый доброе доброй ночи спасибо большое благодарю пожалуйста извини извините
        конечно хорошо отлично замечательно поздравляю рождения счастья очень тоже всегда ещё сейчас
        потом скоро позже вчера утром вечером завтра понедельник вторник среда четверг пятница суббота
        воскресенье неделя месяц год время минут часов встреча работа работе дома домой школа семья
        друзья вместе завтрак обед ужин кофе вода магазин город станция поезд автобус еду приехал
        буду ждать давай можем можно хочу нужно надо знаю думаю понимаю написать позвоню сообщение
        телефон номер вопрос ответ помощь информация фотография правильно правда обязательно возможно
        здесь там куда почему сколько когда потому если только уже просто сегодня дела увидимся
    """,
    "nl" to """
        goedemiddag goedenavond goedemorgen welterusten welkom dankjewel bedankt alsjeblieft sorry gefeliciteerd
        verjaardag natuurlijk zeker misschien graag altijd even straks later meteen gisteren ochtend middag
        avond maandag dinsdag woensdag donderdag vrijdag zaterdag zondag weekend week maand jaar tijd minuten
        afspraak vergadering werk kantoor school thuis familie vrienden kinderen samen ontbijt eten koffie
        water winkel station trein onderweg kom komen gaan wachten blijven kan kunnen wil weet denk begrijp
        maken zien spreken bellen sturen bericht telefoon nummer vraag antwoord helpen informatie foto
        mooi leuk fijn geweldig beter echt heel veel alles iets niets hier daar waar wanneer waarom hoeveel
        deze dit dan ook voor hebben zijn wordt tot snel groeten
    """,
    "pl" to """
        witam cześć dobry dobrego dnia wieczorem dobranoc dziękuję serdecznie proszę przepraszam pozdrawiam
        wszystkiego najlepszego urodziny oczywiście może chyba zawsze teraz później zaraz rano wczoraj
        jutro poniedziałek wtorek środa czwartek piątek sobota niedziela weekend tydzień miesiąc rok czas
        minut godziny spotkanie praca pracy szkoła domu rodzina razem znajomi śniadanie obiad kolacja
        kawa woda sklep stacja pociąg jadę będę czekam mogę możemy chcę wiem myślę rozumiem trzeba
        zadzwonię napiszę wiadomość telefon numer pytanie odpowiedź pomoc informacje zdjęcie pięknie
        świetnie dobrze lepiej wszystko coś nic tutaj gdzie dlaczego ile jeszcze tylko bardzo dużo naprawdę
    """,
    "fr" to """
        salut bonjour merci beaucoup bonsoir bonne journée nuit bienvenue désolé pardon félicitations
        anniversaire plaisir bientôt maintenant toujours vraiment peut-être encore déjà hier demain matin
        après soir lundi mardi mercredi jeudi vendredi samedi dimanche semaine mois année temps minutes
        heures rendez-vous réunion travail bureau école maison famille amis enfants ensemble déjeuner
        dîner café eau magasin gare train arrive aller venir attendre voir savoir faire veux
        peux pouvons pense comprends vais envoyer message téléphone numéro question réponse aide
        informations photo bien très super parfait mieux tout tous quelque chose rien ici comment pourquoi
        quand combien aussi alors avec chez dans pour vous nous suis sommes heureux
    """,
    "uk" to """
        добрий доброго ранку вечора привіт вітаю дякую дуже вдячний прошу вибач вибачте звичайно
        гаразд добре чудово щастя народження завжди тепер зараз потім пізніше скоро вчора вранці
        ввечері понеділок вівторок середа четвер субота неділя вихідні тиждень місяць рік час хвилин
        година зустріч робота роботі школа вдома додому друзі діти разом сніданок обід вечеря кава
        вода магазин місто станція поїзд автобус їду буду чекаю можу можемо хочу треба знаю думаю
        розумію напишу повідомлення телефон номер запитання відповідь допомога інформація фото
        правильно краще все щось нічого тут там куди чому скільки тільки також сьогодні завтра
    """,
    "bg" to """
        здравейте благодаря моля извинявай извинете разбира се чудесно страхотно хубав ден лека нощ
        честит рожден пожелавам винаги сега после скоро утре вчера сутрин вечер понеделник вторник
        сряда четвъртък петък събота неделя седмица месец година време минути часа среща работа
        училище вкъщи семейство приятели деца заедно закуска обяд вечеря кафе вода магазин град
        гара влак автобус идвам пристигам чакам мога можем искам трябва знам мисля разбирам пиша
        изпратя съобщение телефон номер въпрос отговор помощ информация снимка хубаво добре повече
        всичко нещо нищо тук там къде защо колко кога само също вече днес наистина вероятно
    """,
    "sk" to """
        ahojte pozdravujem ďakujem veľmi pekne prosím prepáč gratulujem narodeniny dobrú noc krásny
        určite samozrejme možno vždy teraz potom neskôr hneď skoro včera zajtra večer ráno pondelok
        utorok streda štvrtok piatok sobota nedeľa víkend týždeň mesiac rok čas minút hodín stretnutie
        práca práci škola doma domov rodina priatelia deti spolu raňajky obed večera káva voda obchod
        stanica vlak autobus idem prídem čakám môžem môžeme chcem viem myslím rozumiem napíšem
        pošlem správa telefón číslo otázka odpoveď pomoc informácie fotka super výborne dobre lepšie
        všetko niečo nič ešte kde kedy prečo koľko tiež naozaj preto dnes bude máme
    """,
    "fi" to """
        terve moikka kiitos paljon hyvää iltaa yötä huomenta anteeksi onnittelut syntymäpäivää kyllä
        tietenkin ehkä varmasti aina nyt sitten myöhemmin pian eilen tänään huomenna aamulla illalla
        maanantai tiistai keskiviikko torstai perjantai lauantai sunnuntai viikonloppu viikko kuukausi
        vuosi aika minuuttia tuntia kokous tapaaminen töissä koulu kotona kotiin perhe ystävät lapset
        yhdessä lounas kahvi vesi kauppa asema juna bussi tulen menen odotan voin voidaan haluan
        tiedän luulen ymmärrän kirjoitan viesti puhelin numero kysymys vastaus apua tietoa kuva hyvä
        hienoa kiva kaikki jotain täällä siellä missä milloin miksi myös vielä oikein todella
    """,
    "cs" to """
        ahoj zdravím děkuji děkuju díky moc prosím promiň gratuluji narozeniny dobrou noc krásný den
        určitě samozřejmě možná vždy teď potom později hned brzy včera zítra večer ráno pondělí
        úterý středa čtvrtek pátek sobota neděle víkend týden měsíc rok čas minut hodin schůzka
        práce práci škola doma domů rodina přátelé děti spolu snídaně oběd večeře káva voda obchod
        stanice vlak autobus jdu přijdu čekám můžu můžeme chci vím myslím rozumím napíšu pošlu
        zpráva telefon číslo otázka odpověď pomoc informace fotka skvěle dobře lepší všechno něco
        nic ještě kde kdy proč kolik také hodně opravdu protože dnes bude máme
    """,
    "hr" to """
        pozdrav dobrodošli hvala puno molim oprosti čestitam sretan rođendan lijep dan laku noć
        naravno sigurno možda uvijek sada onda kasnije odmah uskoro jučer danas sutra ujutro navečer
        ponedjeljak utorak srijeda četvrtak petak subota nedjelja vikend tjedan mjesec godina vrijeme
        minuta sati sastanak posao škola doma kući obitelj prijatelji djeca zajedno doručak ručak
        večera kava voda trgovina stanica vlak autobus dolazim idem čekam mogu možemo želim znam
        mislim razumijem šaljem poruka telefon broj pitanje odgovor pomoć informacije slika odlično
        dobro bolje sve nešto ništa ovdje tamo gdje kada zašto koliko također jako stvarno vidimo se
    """,
    "ro" to """
        salut bună mulțumesc mult rog scuze felicitări aniversare frumoasă ziua dimineața seara noapte
        sigur desigur poate mereu acum apoi târziu imediat curând ieri astăzi mâine luni marți miercuri
        joi vineri sâmbătă duminică săptămână lună timp minute ore întâlnire lucru serviciu școală
        acasă familie prieteni copii împreună prânz cină cafea apă magazin oraș gară tren autobuz
        ajung plec aștept putem vreau știu cred înțeleg scriu trimit mesaj telefon număr întrebare
        răspuns ajutor informații fotografie frumos perfect bine tot ceva nimic aici acolo unde când
        cine cum foarte multe pentru și dacă este sunt avem după
    """,
    "sr" to """
        pozdrav dobrodošli hvala puno molim izvini čestitam srećan rođendan lep dan laku noć prijatno
        naravno sigurno možda uvek sada onda kasnije odmah uskoro juče danas sutra ujutru uveče
        ponedeljak utorak sreda četvrtak petak subota nedelja vikend mesec godina vreme minuta sati
        sastanak posao škola kod kuće porodica prijatelji deca zajedno doručak ručak večera kafa voda
        prodavnica stanica voz autobus dolazim idem čekam mogu možemo želim znam mislim razumem
        šaljem poruka telefon broj pitanje odgovor pomoć informacije slika odlično dobro bolje sve
        nešto ništa ovde tamo gde kada zašto koliko takođe jako stvarno vidimo se hoćeš treba
    """,
    "lt" to """
        sveiki labas ačiū prašau atsiprašau sveikinu gimtadienio geros dienos labanakt iki pasimatymo
        žinoma tikrai galbūt visada dabar paskui vėliau tuoj greitai vakar šiandien rytoj ryte vakare
        pirmadienis antradienis trečiadienis ketvirtadienis penktadienis šeštadienis sekmadienis savaitė
        savaitgalis mėnuo metai laikas minutės valandos susitikimas darbas mokykla namuose šeima draugai
        vaikai kartu pusryčiai pietūs vakarienė kava vanduo parduotuvė stotis traukinys autobusas
        važiuoju einu laukiu galiu galime noriu žinau manau suprantu siunčiu žinutė telefonas numeris
        klausimas atsakymas pagalba informacija nuotrauka puiku gerai geriau viskas kažkas nieko čia
        ten kur kada kodėl kiek taip pat labai pasimatysime reikia ačiū
    """,
    "lv" to """
        sveiki čau paldies lūdzu atvaino apsveicu dzimšanas dienā jauku dienu ar labu nakti atā
        protams tiešām varbūt vienmēr tagad pēc tam vēlāk tūlīt drīz vakar šodien rīt rītā vakarā
        pirmdiena otrdiena trešdiena ceturtdiena piektdiena sestdiena svētdiena nedēļa mēnesis gads
        laiks minūtes stundas tikšanās darbs skola mājās ģimene draugi bērni kopā brokastis pusdienas
        vakariņas kafija ūdens veikals stacija vilciens autobuss braucu eju gaidu varu varam gribu
        zinu domāju saprotu sūtu ziņa telefons numurs jautājums atbilde palīdzība informācija bilde
        lieliski labi labāk viss kaut kas nekas šeit tur kur kad kāpēc cik arī ļoti tiekamies vajag
    """,
    "tr" to """
        merhaba selam teşekkürler teşekkür ederim lütfen özür dilerim tebrikler doğum günün kutlu olsun
        iyi günler geceler görüşürüz tabii kesinlikle belki her zaman şimdi sonra birazdan hemen yakında
        dün bugün yarın sabah akşam pazartesi salı çarşamba perşembe cuma cumartesi pazar hafta hafta
        sonu ay yıl zaman dakika saat toplantı okul evde aile arkadaşlar çocuklar birlikte kahvaltı
        öğle yemeği kahve market istasyon tren otobüs geliyorum gidiyorum bekliyorum istiyorum
        biliyorum düşünüyorum anlıyorum gönderiyorum mesaj telefon numara soru cevap yardım bilgi
        fotoğraf harika güzel daha hepsi bir şey hiçbir burada orada nerede neden kadar gerçekten değil
        nasılsın tamam evet hayır lazım gerek
    """,
    "hu" to """
        szia sziasztok helló köszönöm köszi szívesen kérlek bocsánat elnézést gratulálok boldog
        születésnapot reggelt napot estét éjszakát viszlát viszontlátásra természetesen persze talán
        mindig soha most később hamarosan mindjárt tegnap holnap reggel délután este hétfő kedd szerda
        csütörtök péntek szombat vasárnap hétvége hónap idő perc óra találkozó munka iskola otthon
        család barátok gyerekek együtt reggeli ebéd vacsora kávé víz bolt állomás vonat busz megyek
        jövök várok kérek tudok akarok szeretnék tudom gondolom értem küldöm üzenet telefon szám
        kérdés válasz segítség információ kép nagyszerű szép jobb minden valami semmi itt ott hol mikor
        miért mennyi nagyon tényleg találkozunk szeretlek pontosan rendben
    """,
    "et" to """
        tere tsau aitäh tänan palun vabandust palju õnne sünnipäevaks hommikust päevast õhtust head ööd
        nägemist muidugi kindlasti võib-olla alati kunagi praegu hiljem varsti kohe eile täna homme
        hommikul õhtul esmaspäev teisipäev kolmapäev neljapäev reede laupäev pühapäev nädal
        nädalavahetus kuu aasta aeg minut tund koosolek töö kool kodus pere sõbrad lapsed koos
        hommikusöök lõuna õhtusöök kohv vesi pood jaam rong buss lähen tulen ootan saan tahan tean
        arvan mõistan saadan sõnum telefon number küsimus vastus abi teave pilt suurepärane ilus parem
        kõik midagi siin seal kus millal miks palju väga tõesti kohtume armastan kallis hästi rahulikult
    """,
    "sq" to """
        përshëndetje tungjatjeta faleminderit flm lutem falni urime ditëlindjen gëzuar mirëmëngjes mirëdita
        mirëmbrëma natën mirupafshim sigurisht ndoshta gjithmonë kurrë tani vonë menjëherë dje sot nesër
        mëngjes mbrëmje hënë martë mërkurë enjte premte shtunë diel javë fundjavë muaj vit kohë minuta
        orë takim punë shkollë shtëpi familja miqtë fëmijët bashkë mëngjesi dreka darka kafe ujë dyqan
        stacion tren autobus shkoj vij pres mund dua dëshiroj di mendoj kuptoj dërgoj mesazh telefon
        numër pyetje përgjigje ndihmë informacion fotografi shkëlqyeshëm bukur mirë gjithçka diçka asgjë
        këtu atje ku kur pse sa shumë vërtet shihemi zemër
    """,
    "bs" to """
        zdravo ćao hvala puno molim izvini žao čestitam sretan rođendan dobro jutro dan veče laku noć
        doviđenja naravno sigurno možda uvijek nikad sada kasnije uskoro odmah jučer danas sutra ujutro
        navečer ponedjeljak utorak srijeda četvrtak petak subota nedjelja sedmica vikend mjesec godina
        vrijeme minuta sat sastanak posao škola kuća kod kuće porodica prijatelji djeca zajedno doručak
        ručak večera kafa voda prodavnica stanica voz autobus idem dolazim čekam mogu hoću želim znam
        mislim razumijem šaljem poruka telefon broj pitanje odgovor pomoć informacija slika odlično
        lijepo bolje sve nešto ništa ovdje tamo gdje kad zašto koliko mnogo stvarno vidimo se hajde
    """,
    "az" to """
        salam təşəkkür təşəkkürlər edirəm zəhmət olmasa bağışlayın üzr istəyirəm təbrik doğum gününüz
        mübarək sabahınız axşamınız xeyir gecəniz xeyrə sağ olun görüşərik əlbəttə mütləq bəlkə həmişə
        heç vaxt indi sonra tezliklə dərhal dünən bu gün sabah səhər axşam bazar ertəsi çərşənbə cümə
        şənbə həftə həftəsonu ay il vaxt dəqiqə saat görüş iş məktəb evdə ailə dostlar uşaqlar birlikdə
        səhər yeməyi nahar şam qəhvə su mağaza stansiya qatar avtobus gedirəm gəlirəm gözləyirəm
        bilərəm istəyirəm bilirəm düşünürəm başa düşürəm göndərirəm mesaj telefon nömrə sual cavab
        kömək məlumat şəkil əla gözəl daha yaxşı hamısı nəsə burada orada harada niyə nə qədər çox
        həqiqətən bəli xeyr lazım deyil
    """,
    "fa" to """
        سلام درود ممنون مرسی متشکرم تشکر خواهش لطفا ببخشید متاسفم تبریک تولدت مبارک صبح ظهر عصر شب
        بخیر خداحافظ فعلا حتما البته شاید همیشه هرگز الان بعدا زود فوری دیروز امروز فردا شنبه یکشنبه
        دوشنبه سه‌شنبه چهارشنبه پنجشنبه جمعه هفته آخر ماه سال وقت دقیقه ساعت جلسه کار مدرسه خانه خونه
        خانواده دوستان بچه‌ها باهم صبحانه ناهار شام قهوه آب فروشگاه ایستگاه قطار اتوبوس میرم میام
        منتظرم می‌توانم می‌خواهم می‌دانم فکر می‌کنم می‌فهمم می‌فرستم پیام تلفن شماره سوال جواب کمک
        اطلاعات عکس عالی زیبا قشنگ بهتر همه چیزی هیچی اینجا آنجا اونجا کجا چرا چقدر خیلی واقعا بله
        باشه می‌بینمت دوستت دارم عزیزم
    """,
    "ur" to """
        سلام السلام علیکم شکریہ مہربانی براہ کرم معاف معذرت مبارک سالگرہ صبح دوپہر شام رات بخیر خدا حافظ
        ضرور بالکل شاید ہمیشہ کبھی ابھی بعد جلد فورا کل آج پیر منگل بدھ جمعرات جمعہ ہفتہ اتوار مہینہ
        سال وقت منٹ گھنٹہ ملاقات کام اسکول دفتر گھر خاندان دوست بچے ساتھ ناشتہ کھانا چائے پانی دکان
        اسٹیشن ٹرین بس جا رہا ہوں رہی آ انتظار سکتا سکتی چاہتا چاہتی جانتا سمجھ سوچ بھیج پیغام فون نمبر
        سوال جواب مدد معلومات تصویر زبردست خوبصورت اچھا بہتر سب کچھ نہیں یہاں وہاں کہاں کب کیوں کتنا
        بہت واقعی ٹھیک ملتے ہیں
    """
).mapValues { (_, text) -> text.trim().split(Regex("\\s+")) }
