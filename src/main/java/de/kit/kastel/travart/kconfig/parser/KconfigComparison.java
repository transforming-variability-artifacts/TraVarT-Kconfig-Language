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
package de.kit.kastel.travart.kconfig.parser;

import de.kit.kastel.travart.kconfig.model.KconfigGraph;
import de.kit.kastel.travart.kconfig.model.KconfigNode;
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigBooleanChoice;
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigTristateChoice;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigBooleanNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigHexNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigIntNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigStringNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigTristateNode;
import java.util.List;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.logicng.formulas.Formula;
import org.logicng.formulas.FormulaFactory;
import org.logicng.formulas.Variable;

/**
 * A comparison in a condition, for example <code>N=5</code> or
 * <code>S="text"</code>. A formula can only contain variables, so the comparison
 * is stored as a variable with this text as its name.
 *
 * @param left     the symbol on the left side
 * @param operator one of <code>= &lt; &lt;= &gt; &gt;=</code>
 * @param right    a symbol, a number or a text without quotes
 * @param isText   whether the right side is in quotes
 */
public record KconfigComparison(String left, String operator, String right, boolean isText) {

    public static final String EQUAL = "=";

    private static final String WORD = "[\\w./-]+";
    private static final Pattern FORMAT =
            Pattern.compile("(" + WORD + ")(<=|>=|=|<|>)(?:\"(.*)\"|(" + WORD + "))", Pattern.DOTALL);
    private static final String HEX_PREFIX = "0[xX]";
    private static final int HEX_BASE = 16;

    private static final String YES = "y";
    public static final String NO = "n";
    private static final String MODULE = "m";
    /** Compared with a number, these values count as 0, 1 and 2. */
    private static final List<String> VALUES = List.of(NO, MODULE, YES);

    /** Reads the name of a variable. The result is empty if the variable is a symbol. */
    public static Optional<KconfigComparison> of(final Variable variable) {
        Matcher matcher = FORMAT.matcher(variable.name());
        if (!matcher.matches()) {
            return Optional.empty();
        }
        boolean isText = matcher.group(3) != null;
        return Optional.of(new KconfigComparison(
                matcher.group(1), matcher.group(2), isText ? matcher.group(3) : matcher.group(4), isText));
    }

    /** Creates a comparison with a number. The same number always has the same text. */
    public static KconfigComparison ofNumber(
            final String left, final String operator, final int value, final KconfigNode symbol) {
        boolean isHex = symbol instanceof KconfigHexNode && value >= 0;
        return new KconfigComparison(
                left, operator, isHex ? "0x" + Integer.toHexString(value) : String.valueOf(value), false);
    }

    /** Returns the text in the syntax of Kconfig, which is also the name of the variable. */
    @Override
    public String toString() {
        return left + operator + (isText ? "\"" + right + "\"" : right);
    }

    /** Returns the names on both sides that can be symbols. */
    public List<String> symbols() {
        return isText ? List.of(left) : List.of(left, right);
    }

    /** Returns the number, or nothing if the text is not a number or needs more than 32 bits. */
    public static Optional<Integer> toNumber(final String text, final boolean isHex) {
        try {
            return Optional.of(
                    isHex || text.matches(HEX_PREFIX + ".*")
                            ? Integer.valueOf(text.replaceFirst(HEX_PREFIX, ""), HEX_BASE)
                            : Integer.valueOf(text));
        } catch (NumberFormatException e) {
            return Optional.empty();
        }
    }

    /**
     * Returns when both have the same value. This is not written as an equivalence:
     * LogicNG uses the same formula for <code>A &lt;=&gt; B</code> and
     * <code>B &lt;=&gt; A</code>, but the constraint for a symbol has to start with it.
     */
    public static Formula isSame(final Formula first, final Formula second) {
        FormulaFactory f = first.factory();
        return f.or(f.and(first, second), f.and(first.negate(), second.negate()));
    }

    /** Checks whether the value <code>m</code> is possible on one of the two sides. */
    public boolean isTristate(final KconfigGraph graph) {
        return symbols().stream().map(graph.nodes()::get).anyMatch(KconfigComparison::isTristate);
    }

    private static boolean isTristate(KconfigNode node) {
        return node instanceof KconfigTristateNode || node instanceof KconfigTristateChoice;
    }

    /**
     * Replaces all comparisons in a formula, except for the ones with numbers, texts
     * and tristate symbols. This needs the types of all symbols.
     */
    public static Formula resolve(final Formula formula, final KconfigGraph graph) {
        Formula result = formula;
        for (Variable variable : formula.variables()) {
            Optional<KconfigComparison> comparison = of(variable);
            if (comparison.isPresent()) {
                result = result.substitute(variable, comparison.get().resolve(graph, formula.factory()));
            }
        }
        return result;
    }

    private Formula resolve(KconfigGraph graph, FormulaFactory f) {
        KconfigNode first = graph.nodes().get(left);
        KconfigNode second = isText ? null : graph.nodes().get(right);
        if (isSelectable(second) && !isSelectable(first)) {
            return new KconfigComparison(right, mirrored(), left, false).resolve(graph, f);
        }
        if (isSelectable(first)) {
            return resolveSelectable(first, second, f);
        }
        if (first instanceof KconfigIntNode) {
            return resolveNumber(first, second, f);
        }
        if (first instanceof KconfigStringNode && EQUAL.equals(operator)) {
            if (second instanceof KconfigIntNode) {
                throw notSupported("symbols with different types");
            }
            boolean isSymbol = second instanceof KconfigStringNode;
            return f.variable(new KconfigComparison(left, operator, right, !isSymbol).toString());
        }
        if (second instanceof KconfigIntNode || second instanceof KconfigStringNode) {
            // For example 5=N
            return new KconfigComparison(right, mirrored(), left, false).resolve(graph, f);
        }
        if (!EQUAL.equals(operator)) {
            throw notSupported("texts");
        }
        // Two texts: Kconfig uses the name of a symbol that is not defined
        return f.constant(left.equals(right));
    }

    /** Returns the same comparison with the sides swapped, for example <code>5&gt;N</code> for <code>N&lt;5</code>. */
    public KconfigComparison mirror() {
        return new KconfigComparison(right, mirrored(), left, false);
    }

    /** Compares two numbers with this operator. */
    public boolean isMet(final int first, final int second) {
        return switch (operator) {
            case "<" -> first < second;
            case "<=" -> first <= second;
            case ">" -> first > second;
            case ">=" -> first >= second;
            default -> first == second;
        };
    }

    private Formula resolveSelectable(KconfigNode first, KconfigNode second, FormulaFactory f) {
        if (!EQUAL.equals(operator)) {
            throw notSupported("bool and tristate symbols");
        }
        if (second instanceof KconfigIntNode || second instanceof KconfigStringNode) {
            throw notSupported("symbols with different types");
        }
        Formula symbol = f.variable(left);
        String value = toNumber(right, false)
                .filter(v -> v >= 0 && v < VALUES.size())
                .map(VALUES::get)
                .orElse(right);
        if (isTristate(first) || isTristate(second)) {
            return isSelectable(second) || VALUES.contains(value)
                    ? f.variable(new KconfigComparison(left, operator, value, false).toString())
                    : f.falsum();
        }
        if (second == null && NO.equals(value)) {
            return symbol.negate();
        }
        if (isSelectable(second)) {
            return isSame(symbol, f.variable(right));
        }
        return second == null && YES.equals(value) ? symbol : f.falsum();
    }

    private Formula resolveNumber(KconfigNode number, KconfigNode second, FormulaFactory f) {
        if (second instanceof KconfigStringNode) {
            throw notSupported("symbols with different types");
        }
        if (second instanceof KconfigIntNode) {
            return f.variable(toString());
        }
        if (VALUES.contains(right)) {
            return f.variable(
                    ofNumber(left, operator, VALUES.indexOf(right), number).toString());
        }
        if (right.matches("-?\\d+|" + HEX_PREFIX + "[0-9a-fA-F]+")
                || number instanceof KconfigHexNode && right.matches("[0-9a-fA-F]+")) {
            int value = toNumber(right, number instanceof KconfigHexNode && !right.matches("-?\\d+"))
                    .orElseThrow(() -> notSupported("numbers with more than 32 bits"));
            return f.variable(ofNumber(left, operator, value, number).toString());
        }
        if (!EQUAL.equals(operator)) {
            throw notSupported("symbols with different types");
        }
        return f.falsum();
    }

    private static boolean isSelectable(KconfigNode node) {
        return node instanceof KconfigBooleanNode
                || node instanceof KconfigTristateNode
                || node instanceof KconfigBooleanChoice
                || node instanceof KconfigTristateChoice;
    }

    /** The operator after both sides were swapped. */
    private String mirrored() {
        return switch (operator) {
            case "<" -> ">";
            case "<=" -> ">=";
            case ">" -> "<";
            case ">=" -> "<=";
            default -> operator;
        };
    }

    private IllegalStateException notSupported(String what) {
        return new IllegalStateException("The comparison " + this + " is not supported for " + what);
    }
}
