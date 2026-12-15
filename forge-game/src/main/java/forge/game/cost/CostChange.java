package forge.game.cost;

import forge.game.card.Card;

/**
 * One static ability's change to what a spell or ability costs, as {@link CostAdjustment} applied it: the card whose
 * ability raised or reduced the cost, and by what ("{1}", "{W}{W}", or a non-mana part as {@link Cost#toSimpleString}
 * words it). A GUI shows it beside the payment, so a player can see why a spell costs more or less than its printed
 * cost (Arachne, Psionic Weaver: "spells of the chosen type cost {1} more"). The commander tax is one too: its source is
 * the commander.
 */
public record CostChange(Card source, String amount, boolean reduction, Kind kind) {
    /** Where the change comes from: a card's static ability, or the commander tax (rule 903.8). */
    public enum Kind { STATIC, COMMANDER_TAX }

    /** A static ability's change. */
    public CostChange(Card source, String amount, boolean reduction) {
        this(source, amount, reduction, Kind.STATIC);
    }
}
