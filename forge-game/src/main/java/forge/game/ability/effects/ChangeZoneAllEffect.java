package forge.game.ability.effects;

import java.util.List;
import java.util.Map;

import com.google.common.collect.Iterables;
import forge.game.Game;
import forge.game.GameActionUtil;
import forge.game.GameEntityCounterTable;
import forge.game.ability.AbilityFactory;
import forge.game.ability.AbilityKey;
import forge.game.ability.AbilityUtils;
import forge.game.ability.SpellAbilityEffect;
import forge.game.card.*;
import forge.game.player.Player;
import forge.game.player.PlayerCollection;
import forge.game.spellability.SpellAbility;
import forge.game.zone.Zone;
import forge.game.zone.ZoneType;
import forge.util.Lang;
import forge.util.Localizer;
import forge.util.TextUtil;

public class ChangeZoneAllEffect extends SpellAbilityEffect {

    @Override
    public boolean movesCardToOrFromLibrary(final SpellAbility sa) {
        return zoneParamIsLibrary(sa, "Origin") || zoneParamIsLibrary(sa, "Destination");
    }

    @Override
    public void buildSpellAbility(SpellAbility sa) {
        super.buildSpellAbility(sa);
        AbilityFactory.adjustChangeZoneTarget(sa.getMapParams(), sa);
    }

    @Override
    protected String getStackDescription(SpellAbility sa) {
        // TODO build Stack Description will need expansion as more cards are added

        final String[] desc = sa.getDescription().split(":");

        if (desc.length > 1) {
            return desc[1];
        } else {
            return desc[0];
        }
    }

    @Override
    public void resolve(SpellAbility sa) {
        if (!checkValidDuration(sa.getParam("Duration"), sa)) {
            return;
        }

        final Card source = sa.getHostCard();
        final ZoneType destination = ZoneType.smartValueOf(sa.getParam("Destination"));
        final List<ZoneType> origin = ZoneType.listValueOf(sa.getParam("Origin"));

        CardCollection cards;
        PlayerCollection tgtPlayers = getTargetPlayers(sa);
        final Game game = sa.getActivatingPlayer().getGame();

        final boolean everyPlayer = (!sa.usesTargeting() && !sa.hasParam("Defined")) || sa.hasParam("UseAllOriginZones");
        if (everyPlayer) {
            cards = new CardCollection(game.getCardsIn(origin));
            tgtPlayers = game.getPlayers();
        } else {
            cards = tgtPlayers.getCardsIn(origin);
        }

        if (sa.hasParam("Optional")) {
            final String targets = Lang.joinHomogenous(cards);
            final String message;
            if (sa.hasParam("OptionQuestion")) {
                message = TextUtil.fastReplace(sa.getParam("OptionQuestion"), "TARGETS", targets);
            } else {
                message = Localizer.getInstance().getMessage("lblMoveTargetFromOriginToDestination", targets, Lang.joinHomogenous(origin, ZoneType::getTranslatedName), destination.getTranslatedName());
            }

            final Card cardToShow = cards.size() == 1 ? cards.get(0) : null;
            if (!sa.getActivatingPlayer().getController().confirmAction(sa, null, message, cardToShow, null)) {
                return;
            }
        }

        cards = (CardCollection)AbilityUtils.filterListByType(cards, sa.getParam("ChangeType"), sa);

        if (sa.hasParam("TypeLimit")) {
            cards = new CardCollection(Iterables.limit(cards, AbilityUtils.calculateAmount(source, sa.getParam("TypeLimit"), sa)));
        }

        if (sa.hasParam("ForgetOtherRemembered")) {
            source.clearRemembered();
        }

        final String remember = sa.getParam("RememberChanged");
        final String forget = sa.getParam("ForgetChanged");
        final String imprint = sa.getParam("Imprint");
        final boolean random = sa.hasParam("RandomOrder");
        final boolean remLKI = sa.hasParam("RememberLKI");
        final boolean movingToDeck = destination.isDeck();

        final int libraryPos = sa.hasParam("LibraryPosition") ? Integer.parseInt(sa.getParam("LibraryPosition")) : 0;

        if (!random && !sa.hasParam("Shuffle")) {
            if (movingToDeck && cards.size() >= 2) {
                Player p = AbilityUtils.getDefinedPlayers(source, sa.getParam("DefinedPlayer"), sa).get(0);
                cards = (CardCollection) p.getController().orderMoveToZoneList(cards, destination, sa);
            } else {
                cards = (CardCollection) GameActionUtil.orderCardsByTheirOwners(game, cards, destination, sa);
            }
        }

        if (movingToDeck && random) {
            CardLists.shuffle(cards);
        }

        final CardZoneTable triggerList = CardZoneTable.getSimultaneousInstance(sa);
        // Whose libraries a Shuffle shuffles, when no players are defined: the owners of the cards moved (a library is
        // always its owner's), not every player (Burning-Rune Demon shuffled every opponent's library too).
        final PlayerCollection owners = new PlayerCollection();

        for (final Card c : cards) {
            final Zone originZone = game.getZoneOf(c);

            // Fizzle spells so that they are removed from stack (e.g. Summary Dismissal)
            if (originZone.is(ZoneType.Stack)) {
                game.getStack().remove(c);
            }

            if (remLKI) {
                source.addRemembered(CardCopyService.getLKICopy(c));
            }

            Map<AbilityKey, Object> moveParams = AbilityKey.newMap();
            AbilityKey.addCardZoneTableParams(moveParams, triggerList);
            // Face down as it arrives in exile (GameAction.exileFaceDown); nobody is given a look.
            if (destination == ZoneType.Exile && sa.hasParam("ExileFaceDown")) {
                moveParams.put(AbilityKey.ExileFaceDown, List.of());
            }

            if (destination == ZoneType.Battlefield) {
                moveParams.put(AbilityKey.SimultaneousETB, cards);
                if (sa.hasParam("Tapped")) {
                    c.setTapped(true);
                }
                if (sa.hasParam("FaceDown")) {
                    c.turnFaceDown(true);
                    CardFactoryUtil.setFaceDownState(c, sa);
                }
                if (sa.hasParam("WithCountersType")) {
                    CounterType cType = CounterType.getType(sa.getParam("WithCountersType"));
                    int cAmount = AbilityUtils.calculateAmount(c, sa.getParamOrDefault("WithCountersAmount", "1"), sa);
                    GameEntityCounterTable table = new GameEntityCounterTable();
                    table.put(sa.getActivatingPlayer(), c, cType, cAmount);
                    moveParams.put(AbilityKey.CounterTable, table);
                }
            }
            Card movedCard = null;
            if (sa.hasParam("GainControl")) {
                c.setController(sa.getActivatingPlayer(), game.getNextTimestamp());
                movedCard = game.getAction().moveToPlay(c, sa.getActivatingPlayer(), sa, moveParams);
            } else {
                if (destination == ZoneType.Exile && !c.canExiledBy(sa, true)) {
                    continue;
                }
                movedCard = game.getAction().moveTo(destination, c, libraryPos, sa, moveParams);
                if (destination == ZoneType.Exile) {
                    handleExiledWith(movedCard, sa);
                }
            }

            if (!movedCard.getZone().equals(originZone)) {
                owners.add(c.getOwner());
                if (remember != null && (remember.equalsIgnoreCase("True") ||
                        movedCard.isValid(remember, sa.getActivatingPlayer(), source, sa))) {
                    if (!source.isRemembered(movedCard)) {
                        source.addRemembered(movedCard);
                    }
                    if (c.getMeldedWith() != null) {
                        Card meld = game.getCardState(c.getMeldedWith(), null);
                        if (meld != null) {
                            if (!source.isRemembered(meld)) {
                                source.addRemembered(meld);
                            }
                        }
                    }
                    if (c.hasMergedCard()) {
                        for (final Card card : c.getMergedCards()) {
                            if (card == c) continue;
                            if (!source.isRemembered(card)) {
                                source.addRemembered(card);
                            }
                        }
                    }
                }
                if (forget != null) {
                    source.removeRemembered(c);
                }
                if (imprint != null) {
                    source.addImprintedCard(movedCard);
                }
            }
        }

        triggerList.triggerChangesZoneAll(game, sa);

        if (sa.hasParam("AtEOT") && !triggerList.isEmpty()) {
            registerDelayedTrigger(sa, sa.getParam("AtEOT"), triggerList.allCards());
        }

        changeZoneUntilCommand(triggerList, sa);

        // CR 701.20d If an effect would cause a player to shuffle a set of objects into a library,
        // that library is shuffled even if there are no objects in that set. 
        if (sa.hasParam("Shuffle")) {
            //TODO: If destination zone is some other kind of deck like a planar deck, shuffle that instead.
            for (Player p : shuffled(sa, everyPlayer, tgtPlayers, owners)) {
                p.shuffle(sa);
            }
        }
    }

    /**
     * The players whose libraries a Shuffle shuffles. Defined or targeted players: those. Otherwise, a ChangeType with no
     * player in it ("Card", "Creature": Timetwister, Warp World) is every player's set, each shuffled even if empty
     * (CR 701.20d). One that names whose cards ("Card.YouOwn", "Card.IsRemembered", "Permanent.RememberedPlayerOwn")
     * shuffles the owners of the cards moved, and always the activator, even with nothing moved (CR 701.20d): a
     * "search your library ... then shuffle" often moves every found card earlier with NoShuffle and leaves this
     * closing line nothing to move (Thorn, 2026-12-28: Verdant Mastery), and that searched library must still be shuffled.
     */
    private static PlayerCollection shuffled(SpellAbility sa, boolean everyPlayer, PlayerCollection tgtPlayers, PlayerCollection owners) {
        final String type = sa.getParamOrDefault("ChangeType", "Card");
        if (!everyPlayer || !WHOSE.matcher(type).find()) {
            return tgtPlayers;
        }
        final PlayerCollection players = new PlayerCollection();
        for (Player p : tgtPlayers) {
            if (owners.contains(p) || p.equals(sa.getActivatingPlayer())) {
                players.add(p);
            }
        }
        return players;
    }

    /** A ChangeType that says whose cards: You, Opp, Own, Ctrl, Remembered, Imprinted, Targeted, Chosen player, Other, Noted. */
    private static final java.util.regex.Pattern WHOSE = java.util.regex.Pattern.compile("You|Opp|Own|Ctrl|Remembered|Imprinted|Targeted|ChosenPlayer|Other|Noted");
}
