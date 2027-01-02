package app.mikeneko.player

/**
 * La tête de lecture de la vague et des lumières (2.5.2 ; à part, et testée, depuis 4.18.0). Le son arrive par gros paquets : elle
 * avance en temps réel, à chaque image, une demi-seconde derrière le dernier son reçu (il est encore dans le haut-parleur).
 *
 * Le son est relevé avant la platine (`TapeChain`) : en Ultra Slowed, une seconde entendue n'en contient que 0,7. Elle avance donc
 * à la vitesse de l'effet. Avant 4.18.0, à 1 : en ralenti, elle rattrapait le son une à cinq secondes après l'ouverture du
 * lecteur, puis attendait chaque paquet (la vague et la pochette se figeaient, et sautaient) ; en accéléré, elle prenait du retard.
 */
class WaveHead {
    private var place = 0.0
    private var epoch = -1
    private var waiting = 0.0

    /** Ça joue, mais plus aucun son n'arrive depuis un moment : la vague retombe, au lieu de rester figée. */
    val dry: Boolean get() = waiting > DRY_S

    /** Une image, [passed] secondes après la précédente. Rend la place dans le repère de `AudioSpectrum.written`. */
    fun move(passed: Double, playing: Boolean, speed: Float, written: Long, rate: Int, epoch: Int): Long {
        val behind = rate * BEHIND_S * speed
        if (this.epoch != epoch) {
            this.epoch = epoch
            place = written - behind
        }
        if (playing) place += passed * rate * speed
        waiting = if (playing && place > written) waiting + passed else 0.0
        if (place > written) place = written.toDouble() // rattrapé : on attend le paquet suivant
        // (1,6 : juste après un saut ou un nouveau morceau, le haut-parleur se remplit d'un coup ; avant, à 2,4, la vague restait en retard)
        if (place < written - 1.6 * behind) place = written - behind // trop en retard (saut)
        return place.toLong()
    }

    private companion object {
        const val BEHIND_S = 0.5
        const val DRY_S = 0.6
    }
}
