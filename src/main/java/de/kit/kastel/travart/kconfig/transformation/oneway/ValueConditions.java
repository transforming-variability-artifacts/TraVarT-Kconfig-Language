/*******************************************************************************
 * This Source Code Form is subject to the terms of the Mozilla
 * Public License, v. 2.0. If a copy of the MPL was not distributed
 * with this file, You can obtain one at
 * https://mozilla.org/MPL/2.0/.
 *
 * Contributors:
 * 	@author Kevin Feichtinger
 *
 * Copyright 2024 Karlsruhe Institute of Technology (KIT)
 * KASTEL - Dependability of Software-intensive Systems
 * All rights reserved
 *******************************************************************************/
package de.kit.kastel.travart.kconfig.transformation.oneway;

import de.kit.kastel.travart.kconfig.model.KconfigNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigHexNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigIntNode;
import de.kit.kastel.travart.kconfig.transformation.KconfigNames;
import de.kit.kastel.travart.kconfig.transformation.oneway.FeatureValues.Comparison;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.stream.Stream;
import org.logicng.formulas.FType;
import org.logicng.formulas.Formula;
import org.logicng.formulas.FormulaFactory;
import org.logicng.formulas.Literal;
import org.logicng.predicates.satisfiability.SATPredicate;

/**
 * The clauses that decide the value of one number or text. Kconfig can only
 * limit a number with <code>range</code>, and set a text with
 * <code>default</code> when the user does not see it.
 */
final class ValueConditions {

    private final String name;
    private final FeatureValues values;
    private final FormulaFactory f;
    private final List<Limit> lowest = new ArrayList<>();
    private final List<Limit> highest = new ArrayList<>();
    private final List<Text> texts = new ArrayList<>();

    /** A limit for a number: another number or feature. It is needed if no literal of the rest is true. */
    private record Limit(Long number, String feature, List<Literal> rest) {}

    /** The text has to be equal to another text or feature, or different from it. */
    private record Text(Comparison comparison, boolean isEqual, List<Literal> rest) {}

    ValueConditions(String name, FeatureValues values, FormulaFactory f) {
        this.name = name;
        this.values = values;
        this.f = f;
        if (values.symbols().get(name) instanceof KconfigHexNode) {
            lowest.add(new Limit(0L, null, List.of()));
        }
    }

    /**
     * @param own  the comparisons of this value, at least one of them or of the rest
     *             must be true
     * @return whether Kconfig can ensure this
     */
    boolean add(List<Literal> own, List<Literal> rest) {
        if (!values.isNumber(name)) {
            // S != 'a' | S == 'b' only means S != 'a'
            List<Literal> different = own.stream().filter(l -> !l.phase()).toList();
            List<Literal> needed = different.isEmpty() ? own : different;
            if (needed.size() == 1) {
                Literal literal = needed.getFirst();
                texts.add(new Text(values.comparison(literal.name()).orElseThrow(), literal.phase(), rest));
                return literal.phase();
            }
            // Two texts cannot be different from the value at the same time, this is always met
            return !different.isEmpty();
        }
        if (own.size() == 1) {
            return addLimit(own.getFirst(), rest);
        }
        if (own.stream().anyMatch(l -> values.comparison(l.name()).orElseThrow().right() != null)
                || own.stream().map(Literal::phase).distinct().count() > 1) {
            // For example N < 3 | N > 5
            return false;
        }
        // The weakest limit is enough
        Comparator<Literal> byNumber = Comparator.comparing(
                l -> values.comparison(l.name()).orElseThrow().number());
        return addLimit(
                own.stream()
                        .max(own.getFirst().phase() ? byNumber : byNumber.reversed())
                        .orElseThrow(),
                rest);
    }

    private boolean addLimit(Literal literal, List<Literal> rest) {
        Comparison c = values.comparison(literal.name()).orElseThrow();
        if (c.right() == null) {
            (literal.phase() ? highest : lowest)
                    .add(new Limit(literal.phase() ? c.number() : c.number() + 1, null, rest));
            return true;
        }
        if (!literal.phase()) {
            // Kconfig cannot calculate M + 1
            return false;
        }
        boolean isHighest = c.left().equals(name);
        (isHighest ? highest : lowest).add(new Limit(null, isHighest ? c.right() : c.left(), rest));
        return true;
    }

    /** Returns what else must be true, so that no two conditions contradict each other. */
    List<List<Literal>> conflicts() {
        List<List<Literal>> result = new ArrayList<>();
        for (Limit low : lowest) {
            for (Limit high : highest) {
                addConflict(low.rest, high.rest, isAtMost(low, high), result);
            }
        }
        for (Text first : texts) {
            for (Text second : texts) {
                if (first != second
                        && first.isEqual
                        && (!second.isEqual || texts.indexOf(first) < texts.indexOf(second))) {
                    Formula isSame = isSame(first.comparison, second.comparison);
                    addConflict(first.rest, second.rest, second.isEqual ? isSame : isSame.negate(), result);
                }
            }
        }
        return result;
    }

    private static void addConflict(
            List<Literal> first, List<Literal> second, Formula needed, List<List<Literal>> result) {
        if (needed.type() != FType.TRUE) {
            result.add(Stream.of(first, second, List.copyOf(needed.literals()))
                    .flatMap(List::stream)
                    .toList());
        }
    }

    private Formula isAtMost(Limit low, Limit high) {
        if (low.feature != null) {
            return high.feature != null
                    ? values.atMost(low.feature, high.feature)
                    : values.atMost(low.feature, high.number);
        }
        return high.feature != null
                ? values.atMost(high.feature, low.number - 1).negate()
                : f.constant(low.number <= high.number);
    }

    private Formula isSame(Comparison first, Comparison second) {
        if (first.text() != null) {
            return second.text() != null
                    ? f.constant(first.text().equals(second.text()))
                    : values.equalText(other(second), first.text());
        }
        return second.text() != null
                ? values.equalText(other(first), second.text())
                : values.equal(other(first), other(second));
    }

    private String other(Comparison comparison) {
        return comparison.left().equals(name) ? comparison.right() : comparison.left();
    }

    /** Writes the conditions to the symbol. */
    void write(KconfigNode symbol, KconfigNames names, Function<Formula, String> toText) {
        if (symbol instanceof KconfigIntNode number) {
            number.setRanges(ranges(number instanceof KconfigHexNode, names, toText));
        } else {
            writeTexts(symbol, names, toText);
        }
    }

    /** @param number null for another symbol */
    private record Choice(String text, Long number, Formula condition) {}

    /**
     * Kconfig uses the first range whose condition is met. So there is one for every
     * pair of a lowest and a highest number, and the strictest numbers are first.
     */
    private List<String> ranges(boolean isHex, KconfigNames names, Function<Formula, String> toText) {
        List<String> result = new ArrayList<>();
        List<Choice> low = choices(lowest, false, isHex, names);
        List<Choice> high = choices(highest, true, isHex, names);
        Formula rules = f.and(values.rules());
        Formula noneBefore = f.verum();
        for (Choice first : low) {
            for (Choice second : high) {
                if (first.number != null && second.number != null && first.number > second.number) {
                    continue; // Never needed together, see conflicts()
                }
                Formula condition = f.and(first.condition, second.condition);
                if (!f.and(rules, noneBefore, condition).holds(new SATPredicate(f))) {
                    continue; // Another range is always used before
                }
                if (first != low.getLast() || second != high.getLast()) {
                    String when = condition.type() == FType.TRUE ? "" : " if " + toText.apply(condition);
                    result.add(first.text + " " + second.text + when);
                }
                noneBefore = f.and(noneBefore, condition.negate());
            }
        }
        return result;
    }

    private List<Choice> choices(List<Limit> limits, boolean isHighest, boolean isHex, KconfigNames names) {
        Comparator<Limit> byNumber = Comparator.comparing(l -> l.number == null ? 0 : l.number);
        List<Limit> sorted = limits.stream()
                .sorted(isHighest ? byNumber : byNumber.reversed())
                .toList();
        boolean hasFeature = limits.stream().anyMatch(l -> l.feature != null);
        List<Choice> result = new ArrayList<>();
        for (Limit limit : sorted) {
            Formula condition = isNeeded(limit.rest);
            if (hasFeature) {
                // The order is not known, so the condition contains that this is the strictest one
                for (Limit other : sorted) {
                    if (other != limit) {
                        Formula isStrictest = isHighest ? isAtMost(limit, other) : isAtMost(other, limit);
                        condition = f.and(condition, f.or(isNeeded(other.rest).negate(), isStrictest));
                    }
                }
            }
            String text = limit.feature != null ? names.ofValue(limit.feature) : toText(limit.number, isHex);
            if (!result.isEmpty() && result.getLast().text.equals(text)) {
                condition = f.or(result.removeLast().condition, condition);
            }
            result.add(new Choice(text, limit.number, condition));
        }
        long none = isHighest ? Integer.MAX_VALUE : isHex ? 0 : Integer.MIN_VALUE;
        if (!result.isEmpty() && result.getLast().text.equals(toText(none, isHex))) {
            result.removeLast();
        }
        result.add(new Choice(toText(none, isHex), none, f.verum()));
        return result;
    }

    private static String toText(long number, boolean isHex) {
        long inLimits = Math.clamp(number, isHex ? 0 : Integer.MIN_VALUE, Integer.MAX_VALUE);
        return isHex ? "0x" + Long.toHexString(inLimits) : String.valueOf(inLimits);
    }

    private Formula isNeeded(List<Literal> rest) {
        return f.or(rest).negate();
    }

    private void writeTexts(KconfigNode symbol, KconfigNames names, Function<Formula, String> toText) {
        List<String> defaults = new ArrayList<>();
        Formula isFixed = f.falsum();
        for (Text text : texts) {
            if (text.isEqual) {
                Formula condition = isNeeded(text.rest);
                String value = Optional.ofNullable(text.comparison.text())
                        .map(t -> "\"" + FeatureValues.escape(t) + "\"")
                        .orElseGet(() -> names.ofValue(other(text.comparison)));
                defaults.add(value + (condition.type() == FType.TRUE ? "" : " if " + toText.apply(condition)));
                isFixed = f.or(isFixed, condition);
            }
        }
        if (isFixed.type() == FType.TRUE) {
            symbol.setPrompt(null);
            symbol.setPromptCondition(null);
        } else if (symbol.getPrompt() != null && isFixed.type() != FType.FALSE) {
            String canBeChanged = toText.apply(isFixed.negate());
            symbol.setPromptCondition(
                    symbol.getPromptCondition() == null
                            ? canBeChanged
                            : "(" + symbol.getPromptCondition() + ") && (" + canBeChanged + ")");
        }
        defaults.addAll(symbol.getDefaults());
        symbol.setDefaults(defaults);
    }
}
