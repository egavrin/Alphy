package com.alpha.assistant.next

import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import com.alpha.assistant.cloud.NextIdeas
import com.alpha.assistant.semantic.ContentBase
import com.alpha.assistant.semantic.LibrarySearch
import com.alpha.assistant.semantic.SemanticRuntime
import com.alpha.assistant.tools.three.ThreeSceneWebView
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File

/**
 * Alpha 46, C: the binding of the ideas of the next step to the ready entries of the real content base, with no model call. Each idea goes
 * through [NextCandidates.bind] as the app binds it. [FITS] has ideas that an entry shows, [NEAR] ideas near an entry that does not show what
 * the idea promises, and [NONE] ideas with no entry. The ideas marked "real" come from the paid idea checks of 2026-12-02 (evidence/next-step).
 * The test writes `next-bind/bind.json` and asserts C2: at least 80% of [FITS] bind to their entry, and no idea of [NEAR] or [NONE] binds.
 */
class NextBindCheckTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /**
     * The shipped base and search, the embedding model as with a visible app (the model stops when no activity shows), and the scenes as on a
     * phone with a new WebView (the floor of the paid walk check).
     */
    @Before fun shipped() {
        ContentBase.use(null); LibrarySearch.use(null)
        SemanticRuntime.activityStarted()
        ThreeSceneWebView.testFloor = "133.0.0.0"
    }

    @After fun back() {
        SemanticRuntime.activityStopped()
        ThreeSceneWebView.testFloor = null
        ContentBase.use(null); LibrarySearch.use(null)
    }

    @Test fun ideasBindOnlyToTheEntryThatShowsThem() = runBlocking {
        val base = ContentBase.get(context)
        val search = LibrarySearch.get(context).also { it.warm() }
        val rows = JSONArray()
        var right = 0
        var wrong = 0
        var near = 0
        var none = 0
        var realRight = 0
        val times = ArrayList<Long>()
        for ((kind, cases) in listOf(FIT to FITS, NEAR_MISS to NEAR, NO_ENTRY to NONE)) for ((index, case) in cases.withIndex()) {
            val idea = NextIdeas.Idea(case.topic, case.sentence, case.request)
            val language = if (case.request.any { Character.UnicodeBlock.of(it) == Character.UnicodeBlock.CYRILLIC }) "ru" else "en"
            val started = SystemClock.elapsedRealtime()
            val bound = NextCandidates.bind(context, base, search, idea, null, language)
            times += SystemClock.elapsedRealtime() - started
            when {
                kind == FIT && bound == case.entry -> { right++; if (index < REAL_FITS) realRight++ }
                kind == FIT && bound != null -> wrong++
                kind == NEAR_MISS && bound != null -> near++
                kind == NO_ENTRY && bound != null -> none++
            }
            // The nearest views and their closeness, for the record only.
            val nearest = search.found("${idea.topic}. ${idea.request}", scenes = true).views.take(3).map { view ->
                val line = NextCandidates.text(base.entry(view.id)?.opt("line"), language)
                JSONObject().put("id", view.id).put("closeness", line?.let { NextCandidates.closeness(context, "${idea.sentence} ${idea.request}", it) } ?: JSONObject.NULL)
            }
            val wanted = case.entry?.let { NextCandidates.text(base.entry(it)?.opt("line"), language) }
                ?.let { NextCandidates.closeness(context, "${idea.sentence} ${idea.request}", it) }
            rows.put(JSONObject().put("kind", kind).put("topic", case.topic).put("request", case.request).put("want", case.entry ?: JSONObject.NULL)
                .put("wantCloseness", wanted ?: JSONObject.NULL).put("bound", bound ?: JSONObject.NULL).put("nearest", JSONArray(nearest)))
        }
        val sorted = times.sorted()
        val summary = "fits bound right $right of ${FITS.size} (real $realRight of $REAL_FITS), wrong $wrong; near misses bound $near of ${NEAR.size}; " +
            "no entry bound $none of " +
            "${NONE.size}; bind median ${sorted[sorted.size / 2]} ms, max ${sorted.last()} ms"
        File(checkNotNull(context.getExternalFilesDir(null)), "next-bind").apply { mkdirs() }.resolve("bind.json")
            .writeText(JSONObject().put("summary", summary).put("rows", rows).toString(2))
        assertTrue(summary, right * 10 >= FITS.size * 8 && wrong == 0 && near == 0 && none == 0)
    }

    private class Case(val topic: String, val sentence: String, val request: String, val entry: String? = null)

    private companion object {
        const val FIT = "fit"
        const val NEAR_MISS = "near"
        const val NO_ENTRY = "none"
        /** The first fits come from the paid idea checks, the others are written. */
        const val REAL_FITS = 11

        val FITS = listOf(
            // real
            Case("Галактика в 3D", "Свет для растений приходит от Солнца, которое находится внутри нашей Галактики.",
                "Покажи нашу Галактику в 3D и место Солнца в ней.", "space.sky.milky_way_scene"),
            Case("День и ночь", "Ночью растения остаются без солнечного света из-за вращения Земли.",
                "Покажи, как вращение Земли меняет день и ночь.", "space.sky.day_night_turn"),
            Case("Покровы животных", "Кровь питает кожу, а покровы животных бывают удивительно разными.",
                "Покажи, какими бывают покровы животных", "world.animals.body_covers"),
            Case("Солнечная система в 3D", "За звёздным небом птиц начинается пространство Солнечной системы.",
                "Покажи в 3D Солнце и восемь планет на орбитах", "space.scenes.solar_system"),
            Case("Планеты по порядку", "Вокруг Солнца обращаются восемь планет, каждая на своей орбите.",
                "Сравни восемь планет по порядку от Солнца", "space.sky.planets_order"),
            Case("Покровы животных", "У животных бывают разные покровы: от кошачьей шерсти до рыбьей чешуи.",
                "Покажи разные покровы животных", "world.animals.body_covers"),
            Case("Детёныши и родители", "Некоторые малыши совсем не похожи на своих родителей, как котёнок на кошку.",
                "Покажи детёнышей и помоги найти их родителей", "world.animals.animal_babies"),
            Case("Небо в течение дня", "А небо над скалами меняется от утренней зари до звёздной ночи.",
                "Покажи в четыре шага, как меняется небо от утра до ночи.", "space.sky.day_parts"),
            Case("Наша Галактика в 3D", "За ночным небом скрывается спираль нашей Галактики, в которой находится Солнце.",
                "Покажи нашу Галактику в 3D, место Солнца и вид сбоку.", "space.sky.milky_way_scene"),
            Case("Путь воды", "Вода поднимается от корней к листьям по тонким трубочкам.",
                "Покажи, как вода движется от корней к листьям.", "world.plants.water_path"),
            Case("Кровь и лёгкие", "В лёгких кровь забирает кислород и несёт его дальше по телу.",
                "Покажи, как кровь получает кислород в лёгких", "body.human.alveolus_gas_scene"),
            // written in the form of the idea call
            Case("Фазы Луны", "Луна каждую ночь выглядит немного иначе, хотя сама она не меняется.", "Покажи, как меняются фазы Луны", "space.sky.moon_phases"),
            Case("Круговорот воды", "Вода из моря поднимается в небо и возвращается дождём.", "Покажи круговорот воды в природе", "world.weather.water_cycle"),
            Case("Пищевая цепь леса", "В лесу энергия переходит от растений к зайцам, а от них к лисам.", "Покажи пищевую цепь в лесу",
                "world.animals.forest_chain"),
            Case("Превращение бабочки", "Прежде чем стать бабочкой, гусеница прячется в куколке.", "Покажи, как гусеница превращается в бабочку",
                "world.animals.butterfly_growth"),
            Case("Из головастика в лягушку", "Головастик сначала живёт в воде и плавает с хвостиком.", "Покажи, как головастик становится лягушкой",
                "world.animals.frog_growth"),
            Case("Кости скелета", "В теле взрослого человека больше двухсот костей.", "Покажи кости скелета человека", "body.human.skeleton_walk"),
            Case("Путь пищи", "Еда проходит долгий путь, и печень помогает её переварить.", "Покажи путь пищи в теле", "body.human.food_journey"),
            Case("Как дышат лёгкие", "При вдохе лёгкие становятся больше, а при выдохе меньше.", "Покажи, как дышат лёгкие", "body.human.breath_lungs"),
            Case("Пять чувств", "Мы узнаём мир глазами, ушами, носом, языком и кожей.", "Покажи пять органов чувств", "body.outside.five_senses"),
            Case("Почему небо голубое", "Воздух рассеивает синий свет Солнца сильнее других цветов.", "Покажи, почему небо голубое",
                "world.weather.sky_blue_scene"),
            Case("Земля в 3D", "С высоты видно, как облака плывут над материками, а одна сторона Земли в тени.", "Покажи Землю в 3D", "space.scenes.earth"),
            Case("Строение листа", "У листа есть кожица и крошечные отверстия для воздуха.", "Покажи лист в разрезе", "world.plants.leaf_section_parts"),
            Case("Почему лист зелёный", "Лист забирает синий и красный свет, а зелёный отражает.", "Покажи, почему лист зелёный",
                "world.plants.leaf_light_scene"),
            Case("Молекула хлорофилла", "В центре молекулы хлорофилла сидит атом магния.", "Покажи молекулу хлорофилла", "chem.molecules.chlorophyll_scene"),
            Case("Лёд, вода и пар", "Вода бывает твёрдой, жидкой и газообразной, а частицы в ней движутся по-разному.", "Покажи частицы льда, воды и пара",
                "world.things.ice_water_steam"),
            Case("Путь реки", "Каждая река начинается с истока и заканчивается устьем.", "Покажи путь реки от истока до устья", "world.land.river_path"),
            Case("Окаменелости", "Ракушка древнего животного может за миллионы лет стать камнем.", "Покажи, как образуется окаменелость",
                "world.dinosaurs.fossil_forming"),
            Case("Размеры динозавров", "Некоторые динозавры были длиннее школьного автобуса.", "Покажи размеры динозавров рядом с автобусом",
                "world.dinosaurs.dinosaur_sizes"),
            Case("Цепь с лампой", "Лампочка загорается, только когда цепь замкнута.", "Покажи, как замкнуть цепь, чтобы лампа загорелась",
                "world.science.bulb_circuit"),
            Case("Длина тени", "Утром и вечером тени длиннее, чем в полдень.", "Покажи, как меняется длина тени от солнца", "world.science.shadow_length"),
            Case("Путешествие семян", "Семена одуванчика летят по ветру, а репейник цепляется к шерсти.", "Покажи, как путешествуют семена",
                "world.plants.seed_travel"),
            Case("От семечка до помидора", "Помидор начинается с маленького семечка и цветка.", "Покажи, как из семечка вырастает помидор",
                "world.food.seed_to_fruit"),
            Case("Путь хлеба", "Прежде чем попасть на стол, хлеб проходит путь от поля через мельницу.", "Покажи путь хлеба от пшеницы до магазина",
                "world.food.bread_path"),
            Case("Молекула гема", "Кислород в крови держится за атом железа в геме.", "Покажи молекулу гема", "chem.molecules.heme_scene"),
        )

        val NEAR = listOf(
            // real
            Case("Лунные приливы", "Луна тоже притягивает Землю, и океаны заметно на это откликаются.", "Покажи, как Луна вызывает приливы"),
            Case("Удаление Луны", "Луна постепенно удаляется от Земли, и приливы играют в этом свою роль.", "Покажи, почему Луна удаляется от Земли"),
            Case("Падение по орбите", "На самом деле Луна всё время падает, но постоянно промахивается мимо Земли.", "Покажи, как Луна падает вокруг Земли"),
            Case("Скорость лунной орбиты", "При другой скорости Луна могла бы двигаться совсем по другой орбите.", "Покажи, что будет, если изменить скорость Луны"),
            Case("Котята и мама", "Котята мурчат рядом с мамой ещё до того, как откроют глаза.", "Покажи, как котята общаются с мамой"),
            Case("Путь воды в земле", "Часть дождевой воды просачивается глубоко под землю.", "Покажи, куда уходит дождевая вода в земле"),
            Case("Внутри листа", "В клетках листа есть крошечные фабрики, которые ловят свет.", "Покажи, как лист делает сахар внутри клеток."),
            Case("Образование радуги", "После дождя солнечный свет может превратиться в радугу.", "Покажи, как капли дождя создают радугу"),
            Case("Дыхание растений", "Растения не только производят пищу, но и дышат днём и ночью.", "Покажи, как дышат растения"),
            Case("Сердце при беге", "Во время бега сердце начинает работать быстрее.", "Покажи, что происходит с сердцем во время бега"),
            Case("Магнитное поле Земли", "Движение расплавленного металла в ядре создаёт магнитное поле Земли.", "Покажи, как ядро создаёт магнитное поле Земли"),
            // written
            Case("Солнечное затмение", "Иногда Луна закрывает собой Солнце посреди дня.", "Покажи, как происходит солнечное затмение"),
            Case("Кольца Сатурна", "Кольца Сатурна состоят из кусочков льда и камня.", "Покажи, из чего состоят кольца Сатурна"),
            Case("Чёрная дыра", "В центре нашей Галактики прячется огромная чёрная дыра.", "Покажи чёрную дыру в центре Млечного Пути"),
            Case("Перелом кости", "Сломанная кость умеет срастаться сама.", "Покажи, как срастается сломанная кость"),
            // written after the limit change, near the scenes, so that no near miss of this set set the limit
            Case("Вулканы на Земле", "На Земле больше тысячи действующих вулканов.", "Покажи, где на Земле находятся вулканы"),
            Case("Кратеры Луны", "Кратеры на Луне остались от ударов метеоритов.", "Покажи, как появились кратеры на Луне"),
            Case("Пояс астероидов", "Между Марсом и Юпитером летают тысячи астероидов.", "Покажи пояс астероидов"),
            Case("Рождение звёзд", "Новые звёзды рождаются в огромных облаках газа.", "Покажи, как рождаются звёзды"),
            Case("Фотосинтез", "Растения делают сахар из воды и углекислого газа на свету.", "Покажи, как идёт фотосинтез"),
            Case("Группы крови", "У людей бывают разные группы крови.", "Покажи, какие бывают группы крови"),
            Case("Северное сияние", "Северное сияние вспыхивает, когда частицы Солнца врезаются в воздух.", "Покажи, как возникает северное сияние"),
            Case("Ядро клетки", "В ядре клетки хранится план всего организма.", "Покажи, что хранится в ядре клетки"),
            Case("Кашель", "Кашель выталкивает из лёгких пыль и микробов.", "Покажи, как мы кашляем"),
        )

        // real
        val NONE = listOf(
            Case("Эволюция шеи", "Длинная шея жирафа появилась постепенно, на протяжении многих поколений.", "Покажи, как менялась шея предков жирафа"),
            Case("Как паук плетёт паутину", "Паук создаёт паутину с помощью особых органов на брюшке.", "Покажи, как паук плетёт паутину"),
            Case("Дырки в сыре", "Дырки в некоторых сырах появляются благодаря работе бактерий.", "Покажи, как в сыре появляются дырки"),
            Case("Механика мурчания", "Мурчание рождается благодаря быстрым колебаниям в гортани кошки.", "Покажи, как кошка мурчит"),
            Case("Путь хладагента", "Внутри холодильника хладагент проходит по замкнутому кругу.", "Покажи путь хладагента внутри холодильника"),
            Case("Эхолокация летучих мышей", "Летучие мыши используют эхо, чтобы ориентироваться в темноте.", "Покажи, как летучая мышь ориентируется с помощью эха"),
            Case("Полоски и слепни", "Полоски могут мешать слепням приземляться на зебру.", "Покажи, как полоски мешают слепням"),
            Case("Молниеотвод", "Молниеотвод помогает провести разряд в землю и защитить здание.", "Покажи, как работает молниеотвод"),
            Case("Lava cooling", "Lava can cool into surprisingly different kinds of rock.", "Show me how lava turns into rock."),
            Case("Звуки китов", "В океане киты тоже общаются звуками, но их голоса разносятся очень далеко.", "Покажи, как киты общаются под водой"),
        )
    }
}
