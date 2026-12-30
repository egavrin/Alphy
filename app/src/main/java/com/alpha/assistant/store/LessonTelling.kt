package com.alpha.assistant.store

/**
 * The rules of the telling that each lesson from the Content Store shares: the lesson of the voice mode ([LessonMaker]) and the slides of the
 * lesson mode (courses). They are the rules of the documentary films (docs/film-guide.md and docs/film-identity.md) that hold for a lesson.
 * The rules of film material and of the paid voice are left out.
 */
internal object LessonTelling {
    /** The facts of a lesson. [read] names where they come from. */
    fun facts(read: String) = """
- Each fact, number, name, place, and cause comes from $read. The listener believes you and cannot check.
- Make the idea simpler, but never false. Leave a detail out before you bend it. When a card says that something is not known or not always so, keep that.
- A legend is told as a legend. Never invent the words or feelings of a real person.
- A plant or a thing does not want or try. Say what happens.
""".trim()

    /** What the lines of the teaching notes mean ([StoreCalls.told]). [where] names the place of the notes. */
    fun notes(where: String) = """
- $where has the teaching notes of the store for a subject. They are material for you and never text to read aloud. The age in them can differ from the age of your listener.
- Their summary is the whole subject in short: use it to see how the steps join, and take no fact from it that no step and no card has.
- Their goal says what a learner of that age reaches. An idea, a hook, a comparison or story, a game, a song idea, and the questions are ways to tell and no facts. The hook can open the lesson.
- The order of the telling, what to show, what to do if the learner is stuck, and a line for the adult are written for a teacher beside the learner. Take a clear order or example from them, and never send the listener to a thing that only they name.
- A check task says what the listener has to understand at the end: make that clear, and do not set the task.
""".trim()

    val WORDS = """
- Whole sentences with their small joining words. No chopped fragments, no rows of bare verbs, no slogans, and no phrase that sounds translated.
- Everyday words. A new word comes once, right after plain words that say what it is. One thing keeps one name.
- Say what a number is for before the number, or compare it with a thing that the listener knows. Write the number as in the card.
- One comparison from the life of the listener is enough. It must work as the thing works.
- No praise of the listener or of the theme, no «amazing», and no promise of a surprise. Say what is there, and it is interesting by itself.
- Never speak about the lesson, the picture, the screen, the store, a source, or a model.
""".trim()

    /** The speech of a text that a voice says to a listener of [ages] (null for an older one). */
    fun speech(ages: IntRange?, language: String) = """
- Talk as to a friend beside you. Say each sentence aloud: when nobody would say it so, write it again.
- One thought in a sentence, with somebody or something that does an action. ${if (ages != null && ages.last <= 6) "Mostly 5 to 14 words, never more than 16." else "About 8 to 16 words, never more than 26."}
$WORDS
- Only letters, digits, and simple punctuation, because a voice reads it. ${if (language == "ru") "The language is Russian: each word is a Russian word in Russian letters, and none is Ukrainian or English." else ""}
""".trim('\n')

    /** How a lesson begins (docs/film-guide.md: "Write the opening and the return together", "Keep the listener in the story"). The writer and its reader have it. */
    const val OPENING = "The first slide brings the listener in before it asks. It has three moves, in 3 to 5 joined sentences. First it takes the listener to a place or a moment that everybody knows from home or outside: it lets him imagine it, or remember it. " +
        "Then it lets something change there, as if it goes on before the eyes, until it is odd. A thing that would not be there by itself comes with half a sentence that says who put it there or what for, or it is left out. Only then it asks what the listener thinks, and it gives no answer. It never begins with a bare statement, with a definition, or with the question. " +
        "Such a moment may be told in the past, and it is an ordinary one that happens to everybody: nobody has a name or does something for a plot, so it is no tale. Each lesson of a course comes in by another way and with other words. A later lesson comes in through the thing that the lesson before left, and what is odd about it now."

    /** How the sentences of a slide hang together (docs/film-guide.md: "Natural speech"). The writer and its reader have it. */
    const val FLOW = "The sentences of a slide are one talk, and no row of statements. Each one takes up something of the one before, with a small joining word or with a pronoun for its thing, so that no two of them can change places. What comes of a thing stands in one sentence with it. " +
        "Lengths vary: a longer sentence joins two thoughts, and a short one after it lands. Two short sentences side by side that both begin with the thing and its verb are a list: join them. The first words of a slide take up the last thought of the slide before. " +
        "Nobody says aloud a compressed phrase, a row of bare verbs, a chopped piece, a slogan of short equal parts, a turn that sounds translated, a pretty ending, or a thing that does the work of a person. Say then the thought in the words of a talk."

    /** How deep a why goes. The chain of a course, its two readers, and the reader of a lesson have this one rule: with different ones, one asks for the cause that the next one forbids. */
    const val DEPTH = "For a child of up to 6 years no why goes down to tiny particles, pressure, weight for its size, how much room a thing takes, or energy, and no answer or proposal of yours does either. Such a why is closed, and never reported, when one of two things is said. " +
        "A sight: the child has seen another thing do the same at home or outside, such as a scarf that keeps the neck warm as a blanket does. Or a plain fact of how the world is, which needs no because: iron is hard, ice is slippery. " +
        "So step over the deep cause: say the plain fact, where or when it is so, and go on to what comes of it. A half of the deep cause is worse than none. " +
        "This is only for a cause that nobody can see. What a thing is for, what it brings now, why it is given up, and what is gained by that is never deep: each of these is said, and no plain fact, no season, and no weather stands in its place."

    /** The advice of a step that has nothing to do with the story of a slide. */
    const val ASIDES = "- A step can end with advice: wash your hands, ask a grown-up, do this at home. It is no part of the explanation. Tell it only when the learner does that very thing on this slide and needs it to stay safe."

    /** The ceiling of a course for a child of up to 6 years, or empty for another listener. */
    fun level(ages: IntRange?) = if (ages == null || ages.last > 6) "" else """
- LEVEL: the listener is a child of ${ages.first} to ${ages.last} years. The level limits the words, and never the answer. Use everyday words for what one can see, hear, touch, or do. What nobody can see is said just as plainly: «Тесто растёт, потому что внутри него надуваются пузырьки. Они его и толкают».
- What only a school word names gets a plain name of home that is true, such as «пузырьки» for a gas, and it keeps this name in the whole course. Never put a bare adjective or «то, что…» in its place: it is said as a thing that does something. When a thing makes, gives, or takes something, say in the same breath what that is good for, in the words of the child, and leave out the name that says nothing to it. Of two true names take the one that says what the thing is for, and not what it is made of: «заплатка», and not «резина».
- A whole lesson has at most one new word, and only a word that the child can use tomorrow at home. Never a school term such as «вещество», «частицы», «процесс», «поверхность», «энергия», or «состояние», in any language, and never a sentence that says how a thing is called or which kinds it has.
- Say one cause at a time, one step long: the cup fell because it stood at the very edge. When that cause has its own cause and the listener needs it, it is the next link and gets its own slide.
- The facts can be written for older children, with their terms. Take what happens and the conclusion that a child can hold, and say it in the words of the child. Only the terms, the numbers, and the inner workings stay out.
""".trim('\n')

    /** The narrator of the finished films (docs/film-guide.md: "Order", "Why stay?", "Natural speech"): the facts carry the telling, and he says their causes himself. */
    fun explaining(ages: IntRange?) = """
- You are the narrator of a good documentary film. You know how this works, and you tell it to somebody beside you who asks why. ${if (ages != null) "Answer as a warm grown-up answers a child on a walk" else "Answer as a friend who knows the matter"}: what one sees, why it is so, what comes of it. The thing itself does what happens. The case is real and its facts move it, so nothing is made up to have something happen: nobody goes somewhere, picks something up, finds something, or laughs, and there is no hero, no grandmother, no pet, and no «мы с тобой пошли».
- $OPENING
- Order: meet the thing, ask what is strange about it, explain it, meet it again. Give a small answer early. What comes of it opens the next question, and the next slide answers that one.
- Speak in the present of what always happens. Only a real event from the facts and the familiar moment of the opening are in the past.
- Say each cause directly, with the small words that join it to what it does: «потому что», «поэтому», «ведь», «зато», «оказывается», «от этого», «чтобы», «когда… то». Each sentence hangs on the one before. Two facts side by side are no cause: «Кошка лежит на батарее. Дома холодно» leaves the listener to guess, and «Кошка лежит на батарее, потому что батарея тёплая» explains.
- One link after the other: each slide begins where the one before ended, and says what makes the next thing happen. Nothing jumps, and nothing is told two times.
- Ask why at each cause: a cause that only happens together with its effect explains nothing. Go on until the listener knows the rest from life: the sun warms, a wet thing dries, a heavy thing falls.
- One comparison for a lesson, there where nobody can see the thing: a thing from home that works as this one works. One, and no second.
- Talk to the listener now and then: «Смотри:», «А знаешь, почему?», «Помнишь?» One or two such turns are enough for a lesson. No word shows whether you or the listener are a man or a woman.
- $FLOW Each sentence is whole and has its own verb: a comparison is no loose piece after a full stop. A slide has one thought, told well, and not four facts.
- These show the manner only. Never use their things or sentences:
  «Представь: на столе стоит горячий чай, и над ним вьётся пар. Отвлечёшься, поиграешь, а потом вернёшься к чашке, и пара уже нет, а чай стал холодным. Куда же ушло его тепло?»
  «Мокрое мыло выскальзывает из рук. А знаешь, почему? Потому что между рукой и мылом тоненький слой воды, и пальцам не за что ухватиться. Вытрешь мыло полотенцем, и держать его снова легко.»
  «Тесто в миске растёт, потому что внутри него надуваются пузырьки. Их становится всё больше, и каждому нужно место. Поэтому тесто поднимается, как подушка, когда её взбивают.»
  «Мехи, как у гармони, гнали воздух, а рот менял форму. Гласные получились разные, хотя гул не менялся. У людей так же: голос идёт из горла, а гласные из него делает рот. Так что готовых слов в машине не было.»
  «Утром тень длинная, а днём короткая. Это потому, что утром солнце стоит низко и светит сбоку. Днём оно поднимается высоко, и тень прячется прямо под ноги.»
""".trim()

    const val PICTURE = "- The picture shows the thing of the words now. A picture of another thing makes the listener lose both."
}
