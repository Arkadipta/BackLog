package com.backlog.parse

/**
 * Examples for an empty quick-add field's hint (dogfood.md item 13). Each app
 * picks one each time its field opens, so the syntax shows itself over time.
 * Every one uses the D30 sigils, and a test parses each with no warnings and
 * nothing left in its title that looks like a token.
 */
object QuickAddHints {
    val examples: List<String> = listOf(
        "Call bank tomorrow 5pm !high +finance",
        "Pay credit card every month on 5 ^9am +finance",
        "Water plants every 3 days after done @home",
        "Book dentist next tue 9am @phone",
        "Buy milk and eggs @errands",
        "Review the draft fri 4pm @\"Deep work\" +work",
        "Send invoice fri ^30m client:Acme +work",
        "Gym every mon wed fri 7am @health",
        "Read two chapters today 9pm book:Dune",
        "Call mum sunday evening @phone !low",
        "Standup every weekday 9:30 ^5m +work",
        "Renew passport in 2 weeks !med ref:P-1234",
        "Return library books sat @errands",
        "Plan the trip +travel budget:2000 // compare train and flight",
    )

    /** One example, picked with [random]: a value in 0 until 1. */
    fun pick(random: Double): String = examples[(random * examples.size).toInt().coerceIn(examples.indices)]
}
