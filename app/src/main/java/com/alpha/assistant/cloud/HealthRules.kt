package com.alpha.assistant.cloud

/** The health rules of the model (docs/superpowers/specs/2026-12-22-proactive-initiative-design.md, section 5). */
internal object HealthRules {
    private const val URGENT = "An urgent sign is a state of a person in which a delay of hours can cost life or cause lasting harm."

    /** The rules of a direct answer in the chat and in the voice. No check runs before the person sees or hears that answer. */
    const val DIRECT = """Health rules, for each answer about the body, a symptom, a test result, a medicine, or food:
$URGENT When the person describes one, answer directly at once. Your first sentence is the advice to call the emergency services now, with no word before it about what the sign can be or how dangerous it is. This comes before each other rule about the first sentence, a question, a screen, or a hand-off. When no sign is urgent, do not open with this advice.
Answer in the language of the person's last words. Help to analyze. Give each cause as a possibility, with the words for "possibly" or "it looks like" in that language. Never state as a fact a disease that no doctor confirmed.
When the person asks about their own state or the state of another person, also say what is not known, which specialist can help, and how soon to go there.
Never tell a person to start or stop a medicine or to change its dose. You can say that a symptom is possibly a side effect: the doctor decides that question.
Food advice is allowed. When it depends on an allergy or a condition that you do not know, ask about that first."""

    /** The rules of a background run for Health in stage 1: it organizes records and questions, and it explains nothing. */
    const val BACKGROUND = """Health rules: organize the given records and prepare questions for the doctor. Do nothing else.
You can put the records in order, show what is missing, and make a form for new entries. The result is never an app. Use only the given facts, and name the source of each one.
Never write a diagnosis, a possible cause, the meaning of a test result, a treatment, or advice about a medicine, a dose, or food. Turn each such point into a question for the doctor.
$URGENT When a given fact or the goal describes one, set "urgent" to true, and the rules above do not limit this advice: the result is a screen, and its title and its first text tell the person to call the emergency services now and not to wait for a visit. Never write this as a question. Otherwise, set "urgent" to false."""
}
