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

import java.util.List;
import java.util.Optional;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;
import org.antlr.runtime.ANTLRStringStream;
import org.antlr.runtime.CommonTokenStream;
import org.antlr.runtime.RecognitionException;
import org.antlr.runtime.tree.CommonTree;
import org.antlr.runtime.tree.Tree;
import org.logicng.formulas.FType;
import org.logicng.formulas.Formula;
import org.logicng.formulas.FormulaFactory;
import org.logicng.formulas.FormulaFactoryConfig;
import org.logicng.formulas.Implication;
import org.logicng.formulas.Literal;
import org.logicng.formulas.Not;
import org.logicng.formulas.Variable;

/**
 * Converts between Kconfig conditions such as <code>A &amp;&amp; !B</code> and
 * formulas.
 */
public final class KconfigExpressions {

    private static final String YES = "y";
    private static final String NO = "n";
    /** The name of the variable for the constant <code>m</code>. */
    public static final String MODULE = "m";

    private static final String IF = " if ";

    /** The symbol is switched on if the condition is met. */
    public record Select(Variable symbol, Formula condition) {}

    /** The default value of a bool or tristate symbol, for example <code>A if B</code>. */
    public record Default(Formula value, boolean isModule, Formula condition) {}

    /** The value of a number or text, for example of <code>default 5 if A</code>. */
    public record Value(String text, boolean isQuoted, Formula condition) {}

    /** The limits of a number, for example of <code>range 1 100 if A</code>. */
    public record Range(String lower, String upper, Formula condition) {}

    private KconfigExpressions() {}

    /**
     * Creates a factory for the formulas of Kconfig conditions. It does not replace
     * <code>A || !A</code> by <code>y</code>, because the result is <code>m</code> if
     * <code>A</code> is <code>m</code>.
     */
    public static FormulaFactory createFactory() {
        return new FormulaFactory(FormulaFactoryConfig.builder()
                .simplifyComplementaryOperands(false)
                .build());
    }

    /**
     * Builds the formula for a condition in the syntax tree. The comparisons still
     * have to be replaced with {@link KconfigComparison#resolve}, because the types of
     * the symbols are not known here. The constant <code>m</code> is a variable.
     */
    static Formula read(final Tree condition, final FormulaFactory factory) {
        return switch (condition.getType()) {
            case LKCParser.OR -> factory.or(read(condition.getChild(0), factory), read(condition.getChild(1), factory));
            case LKCParser.AND ->
                factory.and(read(condition.getChild(0), factory), read(condition.getChild(1), factory));
            case LKCParser.NOT -> factory.not(read(condition.getChild(0), factory));
            case LKCParser.EQUAL,
                    LKCParser.UNEQUAL,
                    LKCParser.LESS,
                    LKCParser.LESS_EQUAL,
                    LKCParser.GREATER,
                    LKCParser.GREATER_EQUAL -> readComparison(condition, factory);
            default ->
                switch (condition.getText()) {
                    case YES -> factory.verum();
                    case NO -> factory.falsum();
                    default -> factory.variable(condition.getText());
                };
        };
    }

    private static Formula readComparison(final Tree comparison, final FormulaFactory factory) {
        Tree left = comparison.getChild(0);
        Tree right = comparison.getChild(1);
        if (!isWord(left) || !isWord(right)) {
            throw new IllegalStateException(
                    "Only symbols and values can be compared, see line " + comparison.getLine());
        }
        boolean isEqual = comparison.getType() == LKCParser.EQUAL || comparison.getType() == LKCParser.UNEQUAL;
        boolean isSwapped = isEqual && isValue(left) && !isValue(right);
        Tree symbol = isSwapped ? right : left;
        Tree value = isSwapped ? left : right;
        if (symbol.getType() == LKCParser.WORD_QUOTE) {
            // Both sides are texts, so the result is always the same
            return factory.constant(
                    left.getText().equals(right.getText()) == (comparison.getType() == LKCParser.EQUAL));
        }
        Formula result = factory.variable(new KconfigComparison(
                        symbol.getText(),
                        isEqual ? KconfigComparison.EQUAL : comparison.getText(),
                        value.getText(),
                        value.getType() == LKCParser.WORD_QUOTE)
                .toString());
        return comparison.getType() == LKCParser.UNEQUAL ? result.negate() : result;
    }

    private static boolean isWord(final Tree operand) {
        return operand.getType() == LKCParser.WORD || operand.getType() == LKCParser.WORD_QUOTE;
    }

    private static boolean isValue(final Tree operand) {
        return operand.getType() == LKCParser.WORD_QUOTE
                || YES.equals(operand.getText())
                || NO.equals(operand.getText())
                || MODULE.equals(operand.getText());
    }

    /**
     * Builds the formula that has to be true if an element with this select
     * statement is selected: <code>select A if B</code> means "B implies A". Only an
     * implication always keeps its two sides, LogicNG can change the order of all
     * other formulas.
     */
    static Formula readSelect(final CommonTree select, final FormulaFactory factory) {
        Formula target = factory.variable(select.getChild(0).getText());
        if (select.getChildCount() == 1) {
            return target;
        }
        Formula condition = read(select.getChild(1).getChild(0), factory);
        return factory.implication(condition, target);
    }

    /**
     * Returns the text of a default value, for example <code>y if A</code>. The
     * text is kept, because a formula cannot store <code>m</code>.
     */
    static String toText(final Tree option) {
        String value = conditionToText(option.getChild(0));
        if (option.getChildCount() == 1) {
            return value;
        }
        return value + " if " + conditionToText(option.getChild(1).getChild(0));
    }

    static String conditionToText(final Tree condition) {
        return switch (condition.getType()) {
            case LKCParser.OR ->
                conditionToText(condition.getChild(0)) + " || " + conditionToText(condition.getChild(1));
            case LKCParser.AND -> operandToText(condition.getChild(0)) + " && " + operandToText(condition.getChild(1));
            case LKCParser.NOT -> {
                Tree negated = condition.getChild(0);
                yield isComparison(negated) ? "!(" + conditionToText(negated) + ")" : "!" + operandToText(negated);
            }
            case LKCParser.EQUAL,
                    LKCParser.UNEQUAL,
                    LKCParser.LESS,
                    LKCParser.LESS_EQUAL,
                    LKCParser.GREATER,
                    LKCParser.GREATER_EQUAL ->
                conditionToText(condition.getChild(0)) + condition.getText() + conditionToText(condition.getChild(1));
            // The text can be in single quotes in the file
            case LKCParser.WORD_QUOTE -> "\"" + condition.getText().replaceAll("(?<!\\\\)\"", "\\\\\"") + "\"";
            default -> condition.getText();
        };
    }

    private static boolean isComparison(final Tree condition) {
        return switch (condition.getType()) {
            case LKCParser.EQUAL,
                    LKCParser.UNEQUAL,
                    LKCParser.LESS,
                    LKCParser.LESS_EQUAL,
                    LKCParser.GREATER,
                    LKCParser.GREATER_EQUAL -> true;
            default -> false;
        };
    }

    private static String operandToText(final Tree operand) {
        String text = conditionToText(operand);
        return operand.getType() == LKCParser.OR || operand.getType() == LKCParser.AND ? "(" + text + ")" : text;
    }

    /**
     * Builds the formula that is true if the default values switch a symbol on. The
     * first default whose condition is met is used.
     *
     * @param defaults texts such as <code>y if A</code>
     */
    public static Formula readDefaults(final List<String> defaults, final FormulaFactory factory) {
        Formula result = factory.falsum();
        Formula noneBefore = factory.verum();
        for (Default option : readDefaultValues(defaults, factory)) {
            result = factory.or(result, factory.and(noneBefore, option.condition(), option.value()));
            noneBefore = factory.and(noneBefore, factory.not(option.condition()));
        }
        return result;
    }

    /** Reads the default values of a bool or tristate symbol. The value <code>m</code> also switches it on. */
    public static List<Default> readDefaultValues(final List<String> defaults, final FormulaFactory factory) {
        return defaults.stream()
                .map(KconfigExpressions::parseDefault)
                .map(o -> {
                    boolean isModule = MODULE.equals(o.getChild(0).getText());
                    return new Default(
                            isModule ? factory.verum() : read(o.getChild(0), factory),
                            isModule,
                            readLastCondition(o, factory));
                })
                .toList();
    }

    /** Reads the default values of a number or text. */
    public static List<Value> readValues(final List<String> defaults, final FormulaFactory factory) {
        return defaults.stream()
                .map(KconfigExpressions::parseDefault)
                .map(o -> {
                    Tree value = o.getChild(0);
                    boolean isQuoted = value.getType() == LKCParser.WORD_QUOTE;
                    String text = isQuoted ? value.getText().replaceAll("\\\\(.)", "$1") : value.getText();
                    return new Value(text, isQuoted, readLastCondition(o, factory));
                })
                .toList();
    }

    /** Returns the text of a range, for example <code>1 100 if A</code>. */
    static String rangeToText(final Tree option) {
        String condition = readConditionText(option);
        return option.getChild(0).getText() + " " + option.getChild(1).getText()
                + (condition == null ? "" : " if " + condition);
    }

    /** Reads <code>range</code> lines, for example <code>1 100 if A</code>. */
    public static List<Range> readRanges(final List<String> ranges, final FormulaFactory factory) {
        return ranges.stream()
                .map(r -> parseOption("range " + r))
                .map(o -> new Range(o.getChild(0).getText(), o.getChild(1).getText(), readLastCondition(o, factory)))
                .toList();
    }

    private static Formula readLastCondition(final Tree option, final FormulaFactory factory) {
        Tree last = option.getChild(option.getChildCount() - 1);
        return last.getType() == LKCParser.IF ? read(last.getChild(0), factory) : factory.verum();
    }

    /** Builds the formula for a condition that is stored as text, for example <code>A &amp;&amp; !B</code>. */
    public static Formula readCondition(final String text, final FormulaFactory factory) {
        return read(parseDefault(YES + " if " + text).getChild(1).getChild(0), factory);
    }

    /** Returns the text of the condition of an option, or null if it has none. */
    static String readConditionText(final Tree option) {
        Tree last = option.getChildCount() == 0 ? null : option.getChild(option.getChildCount() - 1);
        return last != null && last.getType() == LKCParser.IF ? conditionToText(last.getChild(0)) : null;
    }

    /** Checks whether a condition can only be met if the symbol is selected. */
    static boolean requires(final Tree condition, final String symbol) {
        return switch (condition.getType()) {
            case LKCParser.AND -> requires(condition.getChild(0), symbol) || requires(condition.getChild(1), symbol);
            case LKCParser.UNEQUAL ->
                NO.equals(condition.getChild(1).getText()) && requires(condition.getChild(0), symbol);
            case LKCParser.EQUAL ->
                (YES.equals(condition.getChild(1).getText())
                                || MODULE.equals(condition.getChild(1).getText()))
                        && requires(condition.getChild(0), symbol);
            case LKCParser.WORD_QUOTE -> false;
            default -> condition.getText().equals(symbol);
        };
    }

    private static CommonTree parseDefault(final String text) {
        return parseOption("default " + text);
    }

    private static CommonTree parseOption(final String text) {
        return (CommonTree) parseSymbol("config X\n\t" + text + "\n").getChild(1);
    }

    /** Reads the definition of one symbol. */
    static CommonTree parseSymbol(final String text) {
        LKCLexer lexer = new LKCLexer(new ANTLRStringStream(text));
        LKCParser parser = new LKCParser(new CommonTokenStream(lexer));
        try {
            CommonTree symbol = parser.config_stmt().getTree();
            if (lexer.getErrors().isEmpty() && parser.getErrors().isEmpty()) {
                return symbol;
            }
        } catch (RecognitionException e) {
            throw new IllegalStateException("This cannot be read: " + text, e);
        }
        throw new IllegalStateException("This cannot be read: " + text);
    }

    /** Writes a formula as a Kconfig condition. */
    public static String write(final Formula formula) {
        return switch (formula.type()) {
            case TRUE -> YES;
            case FALSE -> NO;
            case LITERAL -> write((Literal) formula);
            case AND -> join(formula, " && ");
            case OR -> join(formula, " || ");
            case NOT -> "!(" + write(((Not) formula).operand()) + ")";
            // Kconfig has no operator for these
            case IMPL, EQUIV -> write(formula.nnf());
            default -> throw new IllegalArgumentException("Kconfig cannot express " + formula);
        };
    }

    private static String write(final Literal literal) {
        Optional<KconfigComparison> comparison = KconfigComparison.of(literal.variable());
        if (!literal.phase() && comparison.isPresent()) {
            return KconfigComparison.EQUAL.equals(comparison.get().operator())
                    ? literal.name().replaceFirst("=", "!=")
                    : "!(" + literal.name() + ")";
        }
        return (literal.phase() ? "" : "!") + literal.name();
    }

    private static String join(final Formula formula, final String operator) {
        return parts(formula).stream()
                .map(p -> p.type() == FType.LITERAL || p.type() == FType.NOT ? write(p) : "(" + write(p) + ")")
                .collect(Collectors.joining(operator));
    }

    /** Returns the text of an <code>imply</code> line, for example <code>A if B</code>. */
    static String implyToText(final CommonTree option) {
        String condition = readConditionText(option);
        return option.getChild(0).getText() + (condition == null ? "" : IF + condition);
    }

    /** Reads the symbol and the condition of an <code>imply</code> line. */
    public static Select readImply(final String text, final FormulaFactory f) {
        String[] parts = text.split(IF, 2);
        return new Select(f.variable(parts[0]), parts.length == 1 ? f.verum() : readCondition(parts[1], f));
    }

    /** Writes a formula for select as statements, one for each symbol. */
    public static List<String> writeSelects(final Formula formula) {
        return splitSelects(formula).stream()
                .map(s -> "select " + s.symbol().name()
                        + (s.condition().type() == FType.TRUE ? "" : " if " + write(s.condition())))
                .toList();
    }

    /**
     * Splits a formula for select into its symbols. This is the reverse of
     * {@link #readSelect}. Older feature models contain "A or not B" instead of an
     * implication, there the last positive symbol is the selected one.
     */
    public static List<Select> splitSelects(final Formula formula) {
        if (formula.type() == FType.TRUE) {
            // The condition is never met
            return List.of();
        }
        if (formula.type() == FType.AND) {
            return parts(formula).stream()
                    .flatMap(p -> splitSelects(p).stream())
                    .toList();
        }
        if (formula instanceof Variable symbol) {
            return List.of(new Select(symbol, formula.factory().verum()));
        }
        if (formula instanceof Implication implication && implication.right() instanceof Variable symbol) {
            return List.of(new Select(symbol, implication.left()));
        }
        if (formula.type() == FType.OR) {
            List<Formula> parts = parts(formula);
            if (parts.getLast() instanceof Variable symbol) {
                Formula condition = formula.factory().not(formula.factory().or(parts.subList(0, parts.size() - 1)));
                return List.of(new Select(symbol, condition.nnf()));
            }
        }
        throw new IllegalArgumentException("Kconfig cannot select " + formula);
    }

    private static List<Formula> parts(final Formula formula) {
        return StreamSupport.stream(formula.spliterator(), false).toList();
    }
}
