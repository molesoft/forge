package forge.game.combat;

import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Map.Entry;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import com.google.common.collect.*;
import forge.util.IterableUtil;
import org.apache.commons.lang3.tuple.Pair;

import forge.game.GameEntity;
import forge.game.card.Card;
import forge.game.card.CardCollection;
import forge.game.player.Player;
import forge.game.player.PlayerCollection;
import forge.game.staticability.StaticAbility;
import forge.game.staticability.StaticAbilityMustAttack;
import forge.util.collect.FCollection;
import forge.util.collect.FCollectionView;

public class AttackConstraints {

    private final CardCollection possibleAttackers;
    private final FCollectionView<GameEntity> possibleDefenders;
    private final GlobalAttackRestrictions globalRestrictions;

    private final Map<Card, AttackRestriction> restrictions = Maps.newHashMap();
    private final Map<Card, AttackRequirement> requirements = Maps.newHashMap();
    /** Per attacking player, the defenders a static ability makes them attack with at least one of their creatures. */
    private final Map<Player, Multimap<GameEntity, StaticAbility>> playerRequirements = Maps.newHashMap();

    public AttackConstraints(final Combat combat) {
        final Player attacking = combat.getAttackingPlayer();
        // CR 805.10b: under shared team turns the team declares one combined attack, and each attacking player keeps their own requirements
        final PlayerCollection attackingPlayers = attacking.getSharedTeam();
        possibleAttackers = attackingPlayers.getCreaturesInPlay();
        possibleDefenders = combat.getDefenders();
        globalRestrictions = GlobalAttackRestrictions.getGlobalRestrictions(attacking, possibleDefenders);
        for (final Player p : attackingPlayers) {
            playerRequirements.put(p, StaticAbilityMustAttack.mustAttackSpecific(p, possibleDefenders));
        }

        for (final Card possibleAttacker : possibleAttackers) {
            restrictions.put(possibleAttacker, new AttackRestriction(possibleAttacker, possibleDefenders));

            final Multimap<Card, StaticAbility> causesToAttack = StaticAbilityMustAttack.getAttackRequirements(possibleAttacker,
                    possibleAttackers.stream().filter(p -> !p.equals(possibleAttacker)).collect(Collectors.toList()));

            final AttackRequirement r = new AttackRequirement(possibleAttacker, causesToAttack, possibleDefenders);
            requirements.put(possibleAttacker, r);
        }
    }

    public Map<Card, AttackRestriction> getRestrictions() {
        return restrictions;
    }
    public GlobalAttackRestrictions getGlobalRestrictions() {
        return globalRestrictions;
    }

    public Map<Card, AttackRequirement> getRequirements() {
        return requirements;
    }

    /**
     * Get a set of legal attackers.
     * 
     * @return a {@link Pair} of
     *         <ul>
     *         <li>A {@link Map} mapping attacking creatures to defenders;</li>
     *         <li>The number of requirements fulfilled by this attack.</li>
     *         </ul>
     */
    public Pair<Map<Card, GameEntity>, Integer> getLegalAttackers() {
        final int myMax = Math.min(Objects.requireNonNullElse(globalRestrictions.getMax(), Integer.MAX_VALUE), possibleAttackers.size());
        if (myMax == 0) {
            return Pair.of(Collections.emptyMap(), 0);
        }

        final Map<Map<Card, GameEntity>, Integer> possible = new LinkedHashMap<>();
        final List<Attack> reqs = getSortedFilteredRequirements();
        final CardCollection myPossibleAttackers = new CardCollection(possibleAttackers);

        // First, remove all requirements of creatures that aren't going attack this combat anyway
        final CardCollection attackersToRemove = new CardCollection();
        for (final Card attacker : myPossibleAttackers) {
            final Set<AttackRestrictionType> types = restrictions.get(attacker).getTypes();
            if ((types.contains(AttackRestrictionType.NEED_TWO_OTHERS)     && myMax <= 2
                    ) || (
                 types.contains(AttackRestrictionType.NOT_ALONE)           && myMax <= 1
                    ) || (
                 types.contains(AttackRestrictionType.NEED_BLACK_OR_GREEN) && myMax <= 1
                    ) || (
                 types.contains(AttackRestrictionType.NEED_GREATER_POWER)  && myMax <= 1
                            )) {
                reqs.removeIf(findAll(attacker));
                attackersToRemove.add(attacker);
            }
        }
        myPossibleAttackers.removeAll(attackersToRemove);
        attackersToRemove.clear();

        // Next, remove creatures with constraints that can't be fulfilled.
        for (final Card attacker : myPossibleAttackers) {
            final Set<AttackRestrictionType> types = restrictions.get(attacker).getTypes();
            if (types.contains(AttackRestrictionType.NEED_BLACK_OR_GREEN)) {
                if (!myPossibleAttackers.anyMatch(AttackRestrictionType.NEED_BLACK_OR_GREEN.getPredicate(attacker))) {
                    attackersToRemove.add(attacker);
                }
            } else if (types.contains(AttackRestrictionType.NEED_GREATER_POWER)) {
                if (!myPossibleAttackers.anyMatch(AttackRestrictionType.NEED_GREATER_POWER.getPredicate(attacker))) {
                    attackersToRemove.add(attacker);
                }
            }
        }
        myPossibleAttackers.removeAll(attackersToRemove);
        for (final Card toRemove : attackersToRemove) {
            reqs.removeIf(findAll(toRemove));
        }

        // First, successively try each creature that must attack alone.
        for (final Card attacker : myPossibleAttackers) {
            if (restrictions.get(attacker).getTypes().contains(AttackRestrictionType.ONLY_ALONE)) {
                final Attack attack = findFirst(reqs, attacker);
                if (attack == null) {
                    // no requirements, we don't care anymore
                    continue;
                }
                final Map<Card, GameEntity> attackMap = ImmutableMap.of(attack.attacker, attack.defender);
                final int violations = countViolations(attackMap);
                if (violations != -1) {
                    possible.put(attackMap, violations);
                }
                // remove them from the requirements, as they'll not be relevant to this calculation any more
                reqs.removeIf(findAll(attacker));
            }
        }

        // Now try all others (plus empty attack) and count their violations. Iterate the ordered
        // FCollection rather than asSet(): the min() below keeps the first entry on a
        // violation-count tie, so insertion order decides which attack is chosen instead of a
        // HashSet keyed by attack-config maps whose hashCodes come from Card identity hashes,
        // i.e. per-JVM-random - which made the AI's attack nondeterministic.
        final FCollection<Map<Card, GameEntity>> legalAttackers = collectLegalAttackers(reqs, myMax);
        for (final Map<Card, GameEntity> attackMap : legalAttackers) {
            possible.put(attackMap, countViolations(attackMap));
        }
        int empty = countViolations(Collections.emptyMap());
        if (empty != -1) {
            possible.put(Collections.emptyMap(), empty);
        }

        // take the case with the fewest violations
        return possible.entrySet().stream()
                .min(Comparator.comparingInt(Entry::getValue))
                .map(e -> Pair.of(e.getKey(), e.getValue()))
                .orElseThrow(NoSuchElementException::new);
    }

    private FCollection<Map<Card, GameEntity>> collectLegalAttackers(final List<Attack> reqs, final int maximum) {
        return new FCollection<>
                (collectLegalAttackers(Collections.emptyMap(), deepClone(reqs), new CardCollection(), maximum));
    }
    private List<Map<Card, GameEntity>> collectLegalAttackers(final Map<Card, GameEntity> attackers, final List<Attack> reqs, final CardCollection reserved, final int maximum) {
        final List<Map<Card, GameEntity>> result = Lists.newLinkedList();

        int localMaximum = maximum;
        final boolean isLimited = globalRestrictions.getMax() != null;
        final Map<Card, GameEntity> myAttackers = Maps.newHashMap(attackers);
        final Map<GameEntity, Integer> toDefender = new LinkedHashMap<>();
        int attackersNeeded = 0;

        outer: while (!reqs.isEmpty()) {
            final Iterator<Attack> iterator = reqs.iterator();
            final Attack req = iterator.next();
            final boolean isReserved = reserved.contains(req.attacker);

            boolean skip = false;
            if (!isReserved) {
                if (localMaximum <= 0) {
                    // can't add any more creatures (except reserved creatures)
                    skip = true;
                } else if (req.requirements == 0 && attackersNeeded == 0 && reserved.isEmpty()) {
                    // we don't need this creature
                    skip = true;
                }
            }
            final Integer defMax = globalRestrictions.getDefenderMax().get(req.defender);
            if (defMax != null && toDefender.getOrDefault(req.defender, 0) >= defMax) {
                // too many to this defender already
                skip = true;
            } else if (null != CombatUtil.getAttackCost(req.attacker.getGame(), req.attacker, req.defender)) {
                // has to pay a cost: skip!
                skip = true;
            }

            if (skip) {
                iterator.remove();
                continue;
            }

            boolean haveTriedWithout = false;
            final AttackRestriction restriction = restrictions.get(req.attacker);
            final AttackRequirement requirement = requirements.get(req.attacker);

            // construct the predicate restrictions
            final Collection<Predicate<Card>> predicateRestrictions = Lists.newLinkedList();
            for (final AttackRestrictionType rType : restriction.getTypes()) {
                final Predicate<Card> predicate = rType.getPredicate(req.attacker);
                if (predicate != null) {
                    predicateRestrictions.add(predicate);
                }
            }

            if (!requirement.getCausesToAttack().isEmpty()) {
                final List<Attack> clonedReqs = deepClone(reqs);
                for (final Entry<Card, Collection<StaticAbility>> causesToAttack : requirement.getCausesToAttack().asMap().entrySet()) {
                    for (final Attack a : IterableUtil.filter(reqs, findAll(causesToAttack.getKey()))) {
                        a.requirements += causesToAttack.getValue().size();
                    }
                }
                // if maximum < no of possible attackers, try both with and without this creature
                if (isLimited) {
                    // try without
                    clonedReqs.removeIf(findAll(req.attacker));
                    final CardCollection clonedReserved = new CardCollection(reserved);
                    result.addAll(collectLegalAttackers(myAttackers, clonedReqs, clonedReserved, localMaximum));
                    haveTriedWithout = true;
                }
            }

            for (final Predicate<Card> predicateRestriction : predicateRestrictions) {
                if (Sets.union(myAttackers.keySet(), reserved.asSet()).stream().anyMatch(predicateRestriction)) {
                    // predicate fulfilled already, ignore!
                    continue;
                }
                // otherwise: reserve first creature to match it!
                final Attack match = findFirst(reqs, predicateRestriction);
                if (match == null) {
                    // no match: remove this creature completely
                    reqs.removeIf(findAll(req.attacker));
                    continue outer;
                }
                // found one! add it to reserve and lower local maximum
                reserved.add(match.attacker);
                localMaximum--;

                // if limited, try both with and without this creature
                if (!haveTriedWithout && isLimited) {
                    // try without
                    final List<Attack> clonedReqs = deepClone(reqs);
                    clonedReqs.removeIf(findAll(req.attacker));
                    final CardCollection clonedReserved = new CardCollection(reserved);
                    result.addAll(collectLegalAttackers(myAttackers, clonedReqs, clonedReserved, localMaximum));
                    haveTriedWithout = true;
                }
            }

            // finally: add the creature
            myAttackers.put(req.attacker, req.defender);
            toDefender.merge(req.defender, 1, Integer::sum);
            reqs.removeIf(findAll(req.attacker));
            reserved.remove(req.attacker);
            localMaximum--;

            // need two other attackers: set that number to the number of attackers we still need (but never < 0)
            if (restrictions.get(req.attacker).getTypes().contains(AttackRestrictionType.NEED_TWO_OTHERS)) {
                final int previousNeeded = attackersNeeded;
                attackersNeeded = Math.max(3 - (myAttackers.size() + reserved.size()), 0);
                localMaximum -= Math.max(attackersNeeded - previousNeeded, 0);
            } else if (restrictions.get(req.attacker).getTypes().contains(AttackRestrictionType.NOT_ALONE)) {
                attackersNeeded = Math.max(2 - (myAttackers.size() + reserved.size()), 0);
            }
        }

        // success if we've added everything we want
        if (reserved.isEmpty() && attackersNeeded == 0) {
            result.add(myAttackers);
        }

        return result;
    }

    private final static class Attack implements Comparable<Attack> {
        private final Card attacker;
        private final GameEntity defender;
        private int requirements;
        private Attack(final Attack other) {
            this(other.attacker, other.defender, other.requirements);
        }
        private Attack(final Card attacker, final GameEntity defender, final int requirements) {
            this.attacker = attacker;
            this.defender = defender;
            this.requirements = requirements;
        }
        @Override
        public int compareTo(final Attack other) {
            return Integer.compare(this.requirements, other.requirements);
        }
        @Override
        public String toString() {
            return "[" + requirements + "] " + attacker + " to " + defender; 
        }
    }

    private List<Attack> getSortedFilteredRequirements() {
        final List<Attack> result = Lists.newArrayList();
        final Map<Card, List<Pair<GameEntity, Integer>>> sortedRequirements = Maps.transformValues(requirements, AttackRequirement::getSortedRequirements);
        for (final Entry<Card, List<Pair<GameEntity, Integer>>> reqList : sortedRequirements.entrySet()) {
            final AttackRestriction restriction = restrictions.get(reqList.getKey());
            final List<Pair<GameEntity, Integer>> list = reqList.getValue();
            for (Pair<GameEntity, Integer> attackReq : list) {
                if (restriction.canAttack(attackReq.getLeft())) {
                    result.add(new Attack(reqList.getKey(), attackReq.getLeft(), attackReq.getRight()));
                }
            }
        }

        result.sort(Comparator.reverseOrder());

        CardCollection usedAttackers = new CardCollection();
        for (final Entry<Player, Multimap<GameEntity, StaticAbility>> requirementsOf : playerRequirements.entrySet()) {
            Multimap<GameEntity, StaticAbility> playerReqs = MultimapBuilder.hashKeys().arrayListValues().build(requirementsOf.getValue());
            while (!playerReqs.isEmpty()) {
                Map.Entry<GameEntity, Collection<StaticAbility>> playerReq = playerReqs.asMap().entrySet().stream()
                        .max(Comparator.comparing(e -> e.getValue().size())).orElse(null);
                // find best attack to also fulfill the additional requirements, one with a cost would be skipped later
                Attack bestMatch = result.stream().filter(att -> !usedAttackers.contains(att.attacker) && att.defender.equals(playerReq.getKey())
                        && att.attacker.getController().equals(requirementsOf.getKey())
                        && CombatUtil.getAttackCost(att.attacker.getGame(), att.attacker, att.defender) == null).findFirst().orElse(null);
                if (bestMatch != null) {
                    bestMatch.requirements += playerReq.getValue().size();
                    usedAttackers.add(bestMatch.attacker);
                    // recalculate remaining requirements
                    playerReqs.values().removeAll(playerReq.getValue());
                } else {
                    playerReqs.removeAll(playerReq.getKey());
                }
            }
        }
        if (!usedAttackers.isEmpty()) {
            // order could have changed
            result.sort(Comparator.reverseOrder());
        }

        return result;
    }
    private static List<Attack> deepClone(final List<Attack> original) {
        final List<Attack> newList = Lists.newLinkedList();
        for (final Attack attack : original) {
            newList.add(new Attack(attack));
        }
        return newList;
    }
    private static Attack findFirst(final List<Attack> reqs, final Predicate<Card> predicate) {
        for (final Attack req : reqs) {
            if (predicate.test(req.attacker)) {
                return req;
            }
        }
        return null;
    }
    private static Attack findFirst(final List<Attack> reqs, final Card attacker) {
        return findFirst(reqs, attacker::equals);
    }
    private static Predicate<Attack> findAll(final Card attacker) {
        return input -> input.attacker.equals(attacker);
    }

    /**
     * Why {@link #countViolations} finds this attack refused, in words a player can read, for an attack
     * {@link CombatUtil#validateAttackers} refuses: a restriction it breaks, or a requirement it meets less well than
     * the best legal attack does. The first one found, kept short to read on a phone: the next shows once it's fixed.
     * Null when no cause can be named for certain.
     */
    public final String explainViolations(final Map<Card, GameEntity> attackers) {
        final List<String> why = Lists.newArrayList();

        // Restrictions: any one refuses the attack (countViolations: -1).
        for (final GameEntity defender : possibleDefenders) {
            final Integer max = globalRestrictions.getDefenderMax().get(defender);
            final long count = attackers.values().stream().filter(defender::equals).count();
            if (max != null && count > max) {
                why.add(max == 0 ? "No creatures can attack " + defender + "."
                        : "No more than " + creatures(max) + " can attack " + defender + ".");
            }
        }
        final Integer max = globalRestrictions.getMax();
        if (why.isEmpty() && max != null && attackers.size() > max) {
            why.add(max == 0 ? "No creatures can attack." : "No more than " + creatures(max) + " can attack.");
        }
        for (final Entry<Card, GameEntity> attack : attackers.entrySet()) {
            final AttackRestriction restriction = restrictions.get(attack.getKey());
            if (restriction == null) {
                continue;
            }
            final String name = attack.getKey().toString();
            if (!restriction.canAttack(attack.getValue())) {
                why.add(name + " can't attack " + attack.getValue() + ".");
            }
            for (final AttackRestrictionType type : restriction.getViolation(attackers)) {
                why.add(name + restrictionWords(type));
            }
        }
        if (!why.isEmpty()) {
            return why.get(0);
        }
        if (countViolations(attackers) == -1) {
            return null; // refused by a restriction there are no words for here: not certain
        }

        // Requirements: the attack meets fewer than the best legal attack does.
        final Map<Card, GameEntity> best = getLegalAttackers().getLeft();
        for (final Card possibleAttacker : possibleAttackers) {
            final AttackRequirement requirement = requirements.get(possibleAttacker);
            if (requirement == null || !requirement.hasRequirement()) {
                continue;
            }
            final GameEntity mine = attackers.get(possibleAttacker);
            final GameEntity theirs = best.get(possibleAttacker);
            if (requirement.countViolations(mine, attackers) <= requirement.countViolations(theirs, best)) {
                continue;
            }
            final String name = possibleAttacker.toString();
            if (mine == null) {
                if (theirs != null) {
                    final GameEntity only = onlyMostRequired(requirement);
                    why.add(name + " must attack" + (only != null ? " " + only : "") + forcedBy(possibleAttacker) + ".");
                }
                continue;
            }
            // Attacking, but where it's less required, or without a creature it makes attack too.
            final GameEntity only = onlyMostRequired(requirement);
            if (only != null && !only.equals(mine) && only.equals(theirs)) {
                why.add(name + " must attack " + only + forcedBy(possibleAttacker) + ".");
            }
            // As AttackRequirement counts it: one that could attack, at no cost, isn't.
            for (final Card mustAttack : requirement.getCausesToAttack().keySet()) {
                if (!attackers.containsKey(mustAttack) && CombatUtil.canAttack(mustAttack)
                        && CombatUtil.getAttackCost(mustAttack.getGame(), mustAttack, mine) == null) {
                    why.add(mustAttack + " must attack.");
                }
            }
        }
        for (final Entry<Player, Multimap<GameEntity, StaticAbility>> requirementsOf : playerRequirements.entrySet()) {
            final Player player = requirementsOf.getKey();
            final Multimap<StaticAbility, GameEntity> inverted = MultimapBuilder.hashKeys().arrayListValues().build();
            for (final Collection<GameEntity> defenders : Multimaps.invertFrom(requirementsOf.getValue(), inverted).asMap().values()) {
                if (!attacksAny(attackers, player, defenders) && attacksAny(best, player, defenders)) {
                    why.add(player + " must attack " + defenders.stream().map(Object::toString).collect(Collectors.joining(" or "))
                            + " with at least one creature.");
                }
            }
        }
        return why.isEmpty() ? null : why.get(0);
    }

    /**
     * " (Card)" for the one other card that makes [attacker] attack, when that's certain: one static ability's host,
     * not the attacker itself, and no goad (whose source is a player). Otherwise "".
     */
    private static String forcedBy(final Card attacker) {
        if (attacker.isGoaded()) {
            return "";
        }
        final List<Card> sources = StaticAbilityMustAttack.sourcesMustAttack(attacker);
        return sources.size() == 1 && !sources.get(0).equals(attacker) ? " (" + sources.get(0) + ")" : "";
    }

    private static String creatures(final int n) {
        return n == 1 ? "1 creature" : n + " creatures";
    }

    /** The rest of a restriction's keyword after CARDNAME, as {@link AttackRestriction} reads it. */
    private static String restrictionWords(final AttackRestrictionType type) {
        switch (type) {
            case ONLY_ALONE: return " can only attack alone.";
            case NEED_GREATER_POWER: return " can't attack unless a creature with greater power also attacks.";
            case NEED_BLACK_OR_GREEN: return " can't attack unless a black or green creature also attacks.";
            case NOT_ALONE: return " can't attack alone.";
            case NEED_TWO_OTHERS: return " can't attack unless at least two other creatures attack.";
            default: return " can't attack.";
        }
    }

    /**
     * The one defender [requirement] asks for more than any other, or null if none or several. With one defender
     * there's nothing to tell "attack" from "attack that one", so it's null too.
     */
    private static GameEntity onlyMostRequired(final AttackRequirement requirement) {
        final List<Pair<GameEntity, Integer>> sorted = requirement.getSortedRequirements();
        if (sorted.size() < 2) {
            return null;
        }
        final int top = sorted.get(sorted.size() - 1).getRight();
        if (sorted.get(sorted.size() - 2).getRight() == top) {
            return null;
        }
        return top > 0 ? sorted.get(sorted.size() - 1).getLeft() : null;
    }

    private static boolean attacksAny(final Map<Card, GameEntity> attackers, final Player player, final Collection<GameEntity> defenders) {
        return attackers.entrySet().stream().anyMatch(e -> e.getKey().getController().equals(player) && defenders.contains(e.getValue()));
    }

    /**
     * @param attackers
     *            a {@link Map} of each attacking {@link Card} to the
     *            {@link GameEntity} it's attacking.
     * @return the number of requirements violated by this attack, or -1 if a
     *         restriction is violated.
     */
    public final int countViolations(final Map<Card, GameEntity> attackers) {
        if (!globalRestrictions.isLegal(attackers)) {
            return -1;
        }
        for (final Entry<Card, GameEntity> attacker : attackers.entrySet()) {
            final AttackRestriction restriction = restrictions.get(attacker.getKey());
            if (restriction != null && !restriction.canAttack(attacker.getValue(), attackers)) {
                // Violating a restriction!
                return -1;
            }
        }

        int violations = 0;
        for (final Card possibleAttacker : possibleAttackers) {
            final AttackRequirement requirement = requirements.get(possibleAttacker);
            if (requirement != null) {
                violations += requirement.countViolations(attackers.get(possibleAttacker), attackers);
            }
        }

        for (final Entry<Player, Multimap<GameEntity, StaticAbility>> requirementsOf : playerRequirements.entrySet()) {
            final List<GameEntity> attacked = attackers.entrySet().stream()
                    .filter(e -> e.getKey().getController().equals(requirementsOf.getKey())).map(Entry::getValue).collect(Collectors.toList());
            Multimap<StaticAbility, GameEntity> inverted = MultimapBuilder.hashKeys().arrayListValues().build();
            for (Collection<GameEntity> defSet : Multimaps.invertFrom(requirementsOf.getValue(), inverted).asMap().values()) {
                if (Collections.disjoint(defSet, attacked)) {
                    violations++;
                }
            }
        }

        return violations;
    }
}
