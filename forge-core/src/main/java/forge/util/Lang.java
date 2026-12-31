package forge.util;

import com.google.common.collect.Iterables;
import com.google.common.collect.Lists;
import com.google.common.collect.Maps;

import forge.card.CardType;
import forge.util.lang.*;
import org.apache.commons.lang3.StringUtils;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

/**
 * Static library containing language-related utility methods.
 */
public abstract class Lang {

    private static Map<String, Lang> languages = Collections.synchronizedMap(Maps.newHashMap());

    private static Lang instance;
    private static Lang englishInstance;

    public static void createInstance(String localeID) {
        instance = initInstance(localeID);

        // Create english instance for internal usage
        englishInstance = initInstance("en-US");
    }

    public static Lang initInstance(String localeID) {
        return languages.computeIfAbsent(localeID, k -> switch (k.split("-")[0]) {
            case "de" -> new LangGerman();
            case "es" -> new LangSpanish();
            case "it" -> new LangItalian();
            case "zh" -> new LangChinese();
            case "ja" -> new LangJapanese();
            case "ko" -> new LangKorean();
            case "fr" -> new LangFrench();
            case "ru" -> new LangRussian();
            default -> new LangEnglish();
        });
    }

    public static Lang getInstance() {
        return instance;
    }

    public static Lang getEnglishInstance() {
        return englishInstance;
    }

    protected Lang() {
    }

    public String getFontFile() {
        return null;
    }

    public char canDisplayCheck() {
        return ' ';
    }

    /**
     * Return the ordinal suffix (2 characters) for the textual representation
     * of a numbers, eg. "st" for 1 ("first") and "th" for 4 ("fourth").
     * 
     * @param position
     *                 the number to get the ordinal suffix for.
     * @return a string containing two characters.
     */
    public abstract String getOrdinal(final int position);

    public static String joinHomogenous(final String s1, final String s2) {
        final boolean has1 = StringUtils.isNotBlank(s1);
        final boolean has2 = StringUtils.isNotBlank(s2);
        return has1 ? (has2 ? s1 + " and " + s2 : s1) : (has2 ? s2 : "");
    }

    public static <T> String joinHomogenous(final Iterable<T> objects) {
        return joinHomogenous(Lists.newArrayList(objects));
    }

    public static <T> String joinHomogenous(final Collection<T> objects) {
        return joinHomogenous(objects, null, "and");
    }

    public static <T> String joinHomogenous(final Collection<T> objects, final Function<T, String> accessor) {
        return joinHomogenous(objects, accessor, "and");
    }

    public static <T> String joinHomogenous(final Collection<T> objects, final Function<T, String> accessor,
            final String lastUnion) {
        int remaining = objects.size();
        final StringBuilder sb = new StringBuilder();
        for (final T obj : objects) {
            remaining--;
            if (accessor != null) {
                sb.append(accessor.apply(obj));
            } else {
                sb.append(obj);
            }
            if (remaining > 1) {
                sb.append(", ");
            } else if (remaining == 1) {
                sb.append(" ").append(lastUnion).append(" ");
            }
        }
        return sb.toString();
    }

    public static <T> String joinVerb(final List<T> subjects, final String verb) {
        return subjects.size() > 1 || !subjectIsSingle3rdPerson(Iterables.getFirst(subjects, "it").toString()) ? verb
                : verbs3rdPersonSingular(verb);
    }

    public static String joinVerb(final String subject, final String verb) {
        return !Lang.subjectIsSingle3rdPerson(subject) ? verb : verbs3rdPersonSingular(verb);
    }

    public static boolean subjectIsSingle3rdPerson(final String subject) {
        // Will be most simple
        return !"You".equalsIgnoreCase(subject);
    }

    public static String verbs3rdPersonSingular(final String verb) {
        // English is simple - just add (s) for multiple objects.
        return verb + "s";
    }

    public static String getPlural(final String noun) {
        return noun + (noun.endsWith("s") && !noun.endsWith("ds") || noun.endsWith("x") || noun.endsWith("ch") ? "es"
                : noun.endsWith("ds") ? "" : "s");
    }

    public static String nounWithAmount(final int cnt, final String noun) {
        final String countedForm = cnt == 1 ? noun : getPlural(noun);
        final String strCount;
        if (cnt == 1) {
            strCount = startsWithVowel(noun) ? "an " : "a ";
        } else {
            strCount = cnt + " ";
        }
        return strCount + countedForm;
    }

    public static String nounWithNumeral(final int cnt, final String noun) {
        final String countedForm = cnt == 1 ? noun : getPlural(noun);
        return getNumeral(cnt) + " " + countedForm;
    }

    public static String nounWithNumeral(final String cnt, final String noun) {
        if (StringUtils.isNumeric(cnt)) {
            return nounWithNumeral(Integer.parseInt(cnt), noun);
        } else {
            // for X
            return cnt + " " + getPlural(noun);
        }
    }

    public static String nounWithNumeralExceptOne(final int cnt, final String noun) {
        final String countedForm = cnt == 1 ? noun : getPlural(noun);
        final String desc = cnt == 1 ? (Lang.startsWithVowel(countedForm) ? "an" : "a") : getNumeral(cnt);
        return desc + " " + countedForm;
    }

    public static String nounWithNumeralExceptOne(final String cnt, final String noun) {
        if (StringUtils.isNumeric(cnt)) {
            return nounWithNumeralExceptOne(Integer.parseInt(cnt), noun);
        } else {
            // for X
            return cnt + " " + getPlural(noun);
        }
    }

    public abstract String getPossesive(final String name);

    public abstract String getPossessedObject(final String owner, final String object);

    public static boolean startsWithVowel(final String word) {
        return isVowel(word.trim().charAt(0));
    }

    private static final Pattern VOWEL_PATTERN = Pattern.compile("[aeiou]", Pattern.CASE_INSENSITIVE);

    public static boolean isVowel(final char letter) {
        return VOWEL_PATTERN.matcher(String.valueOf(letter)).find();
    }

    public final static String[] numbers0 = new String[] {
            "zero", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine",
            "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen", "seventeen", "eighteen",
            "nineteen" };
    public final static String[] numbers20 = new String[] { "twenty", "thirty", "forty", "fifty", "sixty", "seventy",
            "eighty", "ninety" };

    public static String getNumeral(int n) {
        final String prefix = n < 0 ? "minus " : "";
        n = Math.abs(n);
        if (n >= 0 && n < 20) {
            return prefix + numbers0[n];
        }
        if (n < 100) {
            final int n1 = n % 10;
            final String ones = n1 == 0 ? "" : numbers0[n1];
            return prefix + numbers20[(n / 10) - 2] + " " + ones;
        }
        return Integer.toString(n);
    }

    public String getNickName(final String name) {
        if (name.contains(",")) {
            return name.split(",")[0];
        }
        if (name.contains(":")) {
            return name.split(":")[0];
        }
        return name.split(" ")[0];
    }

    public String buildValidDesc(Collection<String> valid, boolean multiple) {
        return buildValidDesc(valid, multiple ? "and/or" : "or");
    }
    public String buildValidDesc(Collection<String> valid, String join) {
        return joinHomogenous(valid.stream().map(s -> formatValidDesc(s)).collect(Collectors.toList()), null, join);
    }

    public String formatValidDesc(String valid) {
        List<String> commonStuff = List.of(
                //list of common one word non-core type ValidTgts that should be lowercase in the target prompt
                "Player", "Opponent", "Card", "Spell", "Permanent"
        );
        if (commonStuff.contains(valid) || CardType.isACardType(valid)) {
            valid = valid.toLowerCase();
        } else if (valid.contains(".")) {
            return describeFilter(valid, false, null);
        }
        return valid;
    }

    /** Whether {@link #formatValidDesc} leaves out part of any of these filters, having no words for it. */
    public boolean leavesOutLimit(final Collection<String> valid) {
        final List<String> leftOut = new java.util.ArrayList<>();
        for (final String filter : valid) {
            if (filter.contains(".")) {
                describeFilter(filter, false, leftOut);
            }
        }
        return !leftOut.isEmpty();
    }

    /**
     * A script's card filter in words, counted: "Creature.tapped+OppCtrl" is "a tapped creature an opponent controls",
     * or with 3 "three tapped creatures an opponent controls". Alternatives are joined by "or".
     */
    public String describeValid(final String valid, final String cnt) {
        final boolean one = "1".equals(cnt);
        final String words = joinHomogenous(java.util.Arrays.stream(valid.split(","))
                .map(s -> s.contains(".") ? describeFilter(s, !one, null) : one ? formatValidDesc(s) : getPlural(formatValidDesc(s)))
                .collect(Collectors.toList()), null, "or");
        if (!one) {
            return (StringUtils.isNumeric(cnt) ? getNumeral(Integer.parseInt(cnt)) : cnt) + " " + words;
        }
        return words.startsWith("other ") ? "an" + words : (startsWithVowel(words) ? "an " : "a ") + words;
    }

    private static final Pattern NUMBER_LIMIT = Pattern.compile("(cmc|power|toughness)(LE|GE|EQ)([0-9]+|X)");

    /**
     * One filter ("Type.Property+Property") in words. A property without plain words is left out: the text is then less
     * exact, never script code. It's added to leftOut, if there is one.
     */
    private String describeFilter(final String filter, final boolean plural, final Collection<String> leftOut) {
        final int dot = filter.indexOf('.');
        String noun = formatValidDesc(filter.substring(0, dot));
        final StringBuilder before = new StringBuilder();
        final StringBuilder after = new StringBuilder();
        // Said last: "creature you control with power 2 or less", whatever order the script has them in.
        final List<String> with = new java.util.ArrayList<>();
        final List<String> without = new java.util.ArrayList<>();
        for (final String property : filter.substring(dot + 1).split("\\+")) {
            switch (property) {
            case "Other": before.insert(0, "other "); break;
            case "YouCtrl": after.append(" you control"); break;
            case "YouDontCtrl": after.append(" you don't control"); break;
            case "OppCtrl": after.append(" an opponent controls"); break;
            case "DefenderCtrl": after.append(" defending player controls"); break;
            case "YouOwn": after.append(" you own"); break;
            case "YouDontOwn": after.append(" you don't own"); break;
            case "OppOwn": after.append(" an opponent owns"); break;
            case "inZoneStack": noun = "card".equals(noun) ? "spell" : noun + " spell"; break;
            case "inZoneGraveyard": after.append(" in a graveyard"); break;
            case "Opponent": noun = "opponent"; break;
            case "!token": before.append("nontoken "); break;
            case "faceUp": before.append("face-up "); break;
            case "faceDown": before.append("face-down "); break;
            case "IsCommander":
                if ("card".equals(noun)) { noun = "commander"; } else { before.append("commander "); }
                break;
            case "inZoneBattlefield": break; // where a permanent is anyway
            case "ThisTurnEntered": after.append(" that entered this turn"); break;
            case "attackedThisTurn": after.append(" that attacked this turn"); break;
            case "HasCounters": with.add(plural ? "counters on them" : "a counter on it"); break;
            case "hasABasicLandType": with.add("a basic land type"); break;
            case "NoAbilities": with.add("no abilities"); break;
            case "tapped": case "untapped": case "attacking": case "blocking": case "token": case "legendary":
            case "enchanted": case "Historic": case "Permanent":
            case "White": case "Blue": case "Black": case "Red": case "Green": case "Colorless": case "MultiColor":
                before.append("MultiColor".equals(property) ? "multicolored" : property.toLowerCase()).append(" "); break;
            default:
                final java.util.regex.Matcher number = NUMBER_LIMIT.matcher(property);
                if (number.matches()) {
                    final String than = "LE".equals(number.group(2)) ? " or less" : "GE".equals(number.group(2)) ? " or greater" : "";
                    with.add(("cmc".equals(number.group(1)) ? "mana value" : number.group(1)) + " " + number.group(3) + than);
                } else if (property.matches("(with|without|hasKeyword)[A-Z][a-z]+( Strike)?")) {
                    final String keyword = property.replaceFirst("^(without|with|hasKeyword)", "").toLowerCase();
                    (property.startsWith("without") ? without : with).add(keyword);
                } else if (property.matches("named[A-Z].*")) {
                    // A comma would end the filter, so scripts write a name's as ";".
                    after.append(" named ").append(property.substring(5).replace(';', ','));
                } else if (property.matches("non[A-Z][A-Za-z]*")) {
                    final String type = property.substring(3);
                    before.append(CardType.isASubType(type) ? "non-" + type : "non" + type.toLowerCase()).append(" ");
                } else if (CardType.isACardType(property)) {
                    before.append(property.toLowerCase()).append(" ");
                } else if (CardType.isASubType(property)) {
                    before.append(property).append(" ");
                } else if (leftOut != null) {
                    leftOut.add(property);
                }
            }
        }
        if (!with.isEmpty()) {
            after.append(" with ").append(String.join(" and ", with));
        }
        if (!without.isEmpty()) {
            after.append(" without ").append(String.join(" or ", without));
        }
        return before + (plural ? getPlural(noun) : noun) + after;
    }
}
