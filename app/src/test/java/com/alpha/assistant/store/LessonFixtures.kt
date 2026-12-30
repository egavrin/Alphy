package com.alpha.assistant.store

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

/** The contents of two invented subjects by the search contract, and a lesson of ten steps on them as a model can write it by its instructions. */
internal object LessonFixtures {
    const val BIRDS = "test.birds.leave"
    const val WINTER = "test.birds.stay"
    const val CONTENTS = """{"subjects":[
      {"id":"$BIRDS","title":"Перелёт птиц","line":"Почему ласточки улетают","topic":"test.birds","age":5,
       "steps":[{"id":"s1","idea":"Осенью исчезают насекомые","text":"Осенью насекомые прячутся.","cards":["f1"],"show":{"view":"v.wire","action":null}},
                {"id":"s2","idea":"Летят на юг","text":"Ласточки летят в Африку.","cards":["f2"],"show":{"view":"v.flight","action":null}},
                {"id":"s3","idea":"Возвращаются","text":"Весной ласточки возвращаются.","cards":["f3"],"show":null}],
       "must":["Осенью исчезают насекомые"],"summary":[[{"text":"Ласточки едят насекомых.","cards":["f1"]},{"text":"Осенью их нет.","cards":["f1"]}],[{"text":"Весной ласточки возвращаются.","cards":["f3"]}]],
       "telling":{"band":"4-6","idea":"Стол опустел","comparison_or_story":"Как пустая столовая","game":"Мошка и ласточка.","questions":["Кто на ветке?"],"hook":"Куда все делись?","order":["Провод.","Мошки."],
         "check":[{"ask":"Почему улетели?","expect":"Нет мошек."}],"cards":["f1"]},"telling_note":"Сравнения придуманы.",
       "goal_by_age":{"4-6":{"text":"Называет причину.","cards":[]},"11-13":{"text":"Сравнивает виды.","cards":[]}},"adult_note":[{"text":"Посмотрите на провода вместе.","cards":[]}],
       "mistakes":[{"mistake":"Птицы улетают только от холода","do":"Сказать про еду"}],
       "cards":[{"id":"f1","text":"Ласточки едят летающих насекомых.","quote":"q","source":{"title":"Книга","link":"https://example.org/1","licence":"CC"}},
                {"id":"f2","text":"Перелёт длится около 40 дней.","quote":"q","source":{"title":"Книга","link":"https://example.org/2","licence":"CC"}},
                {"id":"f3","text":"Весной они возвращаются к своим гнёздам.","quote":"q","source":{"title":"Книга","link":"https://example.org/3","licence":"CC"}}],
       "views":[{"id":"v.wire","viewKind":"picture","line":"Ласточки на проводе","animated":false,"file":{"name":"a.png","hash":"h"}},
                {"id":"v.flight","viewKind":"picture","line":"Стая летит","animated":true,"file":{"name":"b.svg","hash":"h"}}],
       "needs":[],"related":["$WINTER"]},
      {"id":"$WINTER","title":"Кто зимует","line":"Почему воробей остаётся","topic":"test.birds","age":5,
       "steps":[{"id":"s1","idea":"Воробей ест зёрна","text":"Воробей зимой находит зёрна.","cards":["f1"],"show":{"view":"v.sparrow","action":null}}],
       "must":[],"telling":null,"mistakes":[],
       "cards":[{"id":"f1","text":"Воробьи едят семена и крошки.","quote":"q","source":{"title":"Книга","link":"https://example.org/4","licence":"CC"}}],
       "views":[{"id":"v.sparrow","viewKind":"picture","line":"Воробей на ветке","animated":false,"file":{"name":"c.png","hash":"h"}}],
       "needs":[],"related":[]}]}"""

    const val LESSON = """{"title":"Куда пропали ласточки","question":"Почему ласточки улетели, а воробей остался?","steps":[
      {"say":"Утром на проводе сидело много ласточек. Они толкались и громко щебетали. А вечером провод стал пустым. Рядом на ветке остался один воробей. Куда же все делись?","source":"$BIRDS#s1","view":"v.wire","cards":["f1"]},
      {"say":"Посмотри, что ласточка делала всё лето. Вот она быстро летит над двором. Она открывает клюв и на лету хватает мошку. Потом ещё одну, и ещё. Так она ест: прямо в воздухе.","source":"$BIRDS#s1","view":"v.wire","cards":["f1"]},
      {"say":"Но вот пришла осень. Ночи стали холодные. Мошки спрятались в щели и под кору. Их больше не видно. Ласточка летает над двором, открывает клюв, а там никого нет. Будто пришёл на кухню, а стол пустой.","source":"$BIRDS#s1","view":null,"cards":["f1"]},
      {"say":"Поэтому ласточки собираются на проводе в большую стаю. Они ждут друг друга. А потом вся стая сразу поднимается в небо. Провод качается, и на нём больше никого нет. Вот почему вечером он был пустой.","source":"$BIRDS#s2","view":"v.flight","cards":["f2"]},
      {"say":"Они летят туда, где сейчас тепло и мошек много. Дорога очень длинная. Ласточки летят над полями, над горами и даже над морем. Они спят, просыпаются и снова летят. Весь путь длится около 40 дней.","source":"$BIRDS#s2","view":"v.flight","cards":["f2"]},
      {"say":"А что же наш воробей? Он ведь тоже птица. Но он сидит на той же ветке и никуда не собирается.","source":null,"view":"v.sparrow","cards":[]},
      {"say":"Воробей спрыгнул на землю. Он клюнул зёрнышко, потом крошку возле скамейки. Он крутит головой, прыгает дальше и клюёт снова. Мошки ему сейчас не нужны. Зёрна лежат и осенью, и зимой, поэтому его стол не опустел.","source":"$WINTER#s1","view":"v.sparrow","cards":["f1"]},
      {"say":"Вот и вся разница. Ласточка ловит еду в воздухе, и осенью эта еда пропадает. Воробей собирает еду на земле, и она остаётся. Каждый живёт там, где есть чем позавтракать.","source":"$WINTER#s1","view":"v.sparrow","cards":["f1"]},
      {"say":"Зимой провод так и будет пустым. А потом станет тепло, и мошки вылезут из щелей. И ласточки полетят назад, к своим старым гнёздам. Снова через море, над горами и над полями.","source":"$BIRDS#s3","view":"v.flight","cards":["f3"]},
      {"say":"И однажды утром на проводе снова станет тесно и шумно. Ласточки вернулись, и мошки снова летают над двором. А воробей будет сидеть рядом, на своей ветке. Он-то никуда не улетал.","source":"$BIRDS#s3","view":"v.wire","cards":["f3"]}],
      "bet":{"after":3,"text":"Как ты думаешь, что теперь сделает ласточка?","options":[
        {"text":"Полетит искать мошек","right":true,"reply":"Да, она полетит туда, где мошки ещё летают."},
        {"text":"Уснёт до весны","right":false,"reply":"Так делает ёжик, он спит в норке. А ласточка полетит туда, где мошки ещё летают."},
        {"text":"Станет есть снег","right":false,"reply":"Снег похож на крупу, но им не наешься. Ласточка полетит туда, где мошки ещё летают."}]}}"""

    val material: LessonMaterial get() = LessonMaterial.parse(CONTENTS)
    val lesson: JsonObject get() = Json.parseToJsonElement(LESSON).jsonObject

    fun JsonObject.with(name: String, value: JsonElement) = JsonObject(this + (name to value))
    /** The lesson with the field [name] of step [n] (from 1) changed. */
    fun step(n: Int, name: String, value: JsonElement): JsonObject = lesson.with("steps", JsonArray(lesson.getValue("steps").jsonArray.mapIndexed { index, step ->
        if (index == n - 1) step.jsonObject.with(name, value) else step }))
    fun text(value: String) = JsonPrimitive(value)
}
