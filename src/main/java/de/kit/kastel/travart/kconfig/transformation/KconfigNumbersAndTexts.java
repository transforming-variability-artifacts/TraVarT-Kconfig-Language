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
package de.kit.kastel.travart.kconfig.transformation;

import at.jku.cps.travart.core.helpers.TraVarTUtils;
import de.kit.kastel.travart.kconfig.model.KconfigGraph;
import de.kit.kastel.travart.kconfig.model.KconfigNode;
import de.kit.kastel.travart.kconfig.model.nodes.menu.KconfigMenuNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigHexNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigIntNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigStringNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigValueNode;
import de.kit.kastel.travart.kconfig.parser.KconfigComparison;
import de.kit.kastel.travart.kconfig.parser.KconfigExpressions;
import de.kit.kastel.travart.kconfig.parser.KconfigExpressions.Range;
import de.kit.kastel.travart.kconfig.parser.KconfigExpressions.Value;
import de.vill.model.Feature;
import de.vill.model.FeatureModel;
import de.vill.model.FeatureType;
import de.vill.model.building.VariableReference;
import de.vill.model.constraint.AndConstraint;
import de.vill.model.constraint.Constraint;
import de.vill.model.constraint.EqualEquationConstraint;
import de.vill.model.constraint.ExpressionConstraint;
import de.vill.model.constraint.GreaterEqualsEquationConstraint;
import de.vill.model.constraint.GreaterEquationConstraint;
import de.vill.model.constraint.ImplicationConstraint;
import de.vill.model.constraint.LiteralConstraint;
import de.vill.model.constraint.LowerEqualsEquationConstraint;
import de.vill.model.constraint.LowerEquationConstraint;
import de.vill.model.constraint.NotConstraint;
import de.vill.model.constraint.NotEqualsEquationConstraint;
import de.vill.model.constraint.OrConstraint;
import de.vill.model.expression.Expression;
import de.vill.model.expression.LiteralExpression;
import de.vill.model.expression.NumberExpression;
import de.vill.model.expression.StringExpression;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.logicng.formulas.FType;
import org.logicng.formulas.Formula;
import org.logicng.formulas.FormulaFactory;

/**
 * Symbols with the type <code>int</code>, <code>hex</code> or
 * <code>string</code> become Integer and String features. In Kconfig, they
 * cannot be switched off: they have a value exactly if their conditions are met.
 * <ul>
 * <li>A <code>range</code> becomes a constraint and is stored in the attribute
 * <code>range</code>.</li>
 * <li>When the user does not see the symbol, its default decides the value. This
 * is a constraint too.</li>
 * <li>UVL has no hexadecimal numbers. The attribute <code>hex</code> stores that
 * the way back has to write them.</li>
 * </ul>
 */
public final class KconfigNumbersAndTexts {

    public static final String RANGE_ATTRIBUTE = "range";
    public static final String HEX_ATTRIBUTE = "hex";

    private static final Logger LOGGER = LogManager.getLogger();

    private KconfigNumbersAndTexts() {}

    /** Gives the feature of a number or string symbol the right type, and writes the properties of the symbol to it. */
    public static void addToFeature(final KconfigNode node, final Feature feature) {
        if (node instanceof KconfigStringNode) {
            feature.setFeatureType(FeatureType.STRING);
        } else if (node instanceof KconfigIntNode number) {
            feature.setFeatureType(FeatureType.INT);
            if (node instanceof KconfigHexNode) {
                TraVarTUtils.addAttribute(feature, HEX_ATTRIBUTE, true);
            }
            if (!number.getRanges().isEmpty()) {
                TraVarTUtils.addAttribute(
                        feature,
                        RANGE_ATTRIBUTE,
                        KconfigPrompts.toUvlText(String.join(KconfigDefaults.SEPARATOR, number.getRanges())));
            }
        }
    }

    /** The way back: creates the symbol, or nothing if the feature has no number or text. */
    public static Optional<KconfigNode> createNode(final Feature feature, final KconfigMenuNode enclosing) {
        String name = feature.getFeatureName();
        if (feature.getFeatureType() == FeatureType.STRING) {
            return Optional.of(new KconfigStringNode(name, enclosing));
        }
        if (feature.getFeatureType() != FeatureType.INT) {
            return Optional.empty();
        }
        boolean isHex = Boolean.TRUE.equals(TraVarTUtils.getAttributeValue(feature, HEX_ATTRIBUTE));
        KconfigIntNode number = isHex ? new KconfigHexNode(name, enclosing) : new KconfigIntNode(name, enclosing);
        if (TraVarTUtils.getAttributeValue(feature, RANGE_ATTRIBUTE) instanceof String text) {
            number.setRanges(KconfigDefaults.split(text));
        }
        return Optional.of(number);
    }

    /**
     * Returns when the user or a default gives a value to the symbol, without the
     * <code>depends on</code> lines.
     */
    public static Formula hasValue(final KconfigNode node, final KconfigGraph graph, final FormulaFactory f) {
        return f.or(
                visible(node, graph, f),
                f.or(readDefaults(node, graph, f).stream().map(Value::condition).toList()));
    }

    private static List<Value> readDefaults(KconfigNode node, KconfigGraph graph, FormulaFactory f) {
        return KconfigExpressions.readValues(node.getDefaults(), f).stream()
                .map(v -> new Value(
                        v.text(), v.isQuoted(), KconfigPromptConditions.withoutUndefined(v.condition(), graph, f)))
                .toList();
    }

    private static List<Range> readRanges(KconfigIntNode number, KconfigGraph graph, FormulaFactory f) {
        return KconfigExpressions.readRanges(number.getRanges(), f).stream()
                .map(r -> new Range(
                        r.lower(), r.upper(), KconfigPromptConditions.withoutUndefined(r.condition(), graph, f)))
                .toList();
    }

    private static Formula visible(KconfigNode node, KconfigGraph graph, FormulaFactory f) {
        return node.getPrompt() == null ? f.falsum() : KconfigPromptConditions.read(node, graph, f);
    }

    /** Adds the constraints for the value of a symbol. */
    public static void addConstraints(
            final FeatureModel fm, final KconfigNode node, final KconfigGraph graph, final FormulaFactory f) {
        List<Range> ranges = node instanceof KconfigIntNode number ? readRanges(number, graph, f) : List.of();
        Formula isThere = f.variable(node.getName());
        Formula noneBefore = isThere;
        for (Range range : ranges) {
            Optional<Expression> lower = expression(range.lower(), false, node, graph);
            Optional<Expression> upper = expression(range.upper(), false, node, graph);
            if (lower.isPresent() && upper.isPresent()) {
                add(
                        fm,
                        f.and(noneBefore, range.condition()),
                        new AndConstraint(
                                new GreaterEqualsEquationConstraint(reference(node), lower.get()),
                                new LowerEqualsEquationConstraint(reference(node), upper.get())));
            }
            noneBefore = f.and(noneBefore, f.not(range.condition()));
        }
        noneBefore = f.and(isThere, visible(node, graph, f).negate());
        for (Value value : readDefaults(node, graph, f)) {
            addDefault(fm, node, value, f.and(noneBefore, value.condition()), ranges, graph);
            noneBefore = f.and(noneBefore, f.not(value.condition()));
        }
    }

    /** A default outside of the range is changed to the nearest limit. */
    private static void addDefault(
            FeatureModel fm, KconfigNode node, Value value, Formula condition, List<Range> ranges, KconfigGraph graph) {
        FormulaFactory f = condition.factory();
        Formula noneBefore = condition;
        for (Range range : ranges) {
            Optional<Integer> number = number(value.text(), node);
            Optional<Integer> lower = number(range.lower(), node);
            Optional<Integer> upper = number(range.upper(), node);
            if (number.isPresent() && lower.isPresent() && upper.isPresent()) {
                int inRange = Math.max(lower.get(), Math.min(upper.get(), number.get()));
                add(
                        fm,
                        f.and(noneBefore, range.condition()),
                        new EqualEquationConstraint(reference(node), new NumberExpression(inRange)));
            }
            noneBefore = f.and(noneBefore, f.not(range.condition()));
        }
        Formula noRange = noneBefore;
        expression(value.text(), value.isQuoted(), node, graph)
                .ifPresent(e -> add(fm, noRange, new EqualEquationConstraint(reference(node), e)));
    }

    private static void add(FeatureModel fm, Formula condition, Constraint value) {
        // Another number or text can only be used when it is there
        FormulaFactory f = condition.factory();
        Formula when = f.and(
                condition,
                f.and(value.getReferences().stream()
                        .map(r -> f.variable(r.getIdentifier()))
                        .distinct()
                        .toList()));
        if (when.type() != FType.FALSE) {
            TraVarTUtils.addOwnConstraint(fm, new ImplicationConstraint(toConstraint(when), value));
        }
    }

    /** Returns the value for UVL: a number, a text or another symbol. */
    private static Optional<Expression> expression(
            String text, boolean isQuoted, KconfigNode node, KconfigGraph graph) {
        if (!isQuoted && KconfigValueNode.isNumberOrText(graph.nodes().get(text))) {
            return Optional.of(reference(graph.nodes().get(text)));
        }
        if (node instanceof KconfigStringNode) {
            return Optional.of(new StringExpression(KconfigPrompts.toUvlText(text)));
        }
        Optional<Integer> number = number(text, node);
        if (number.isEmpty()) {
            LOGGER.warn(
                    "The value {} of {} is not a number that UVL can read, there is no constraint for it",
                    text,
                    node.getName());
        }
        return number.map(NumberExpression::new);
    }

    private static Optional<Integer> number(String text, KconfigNode node) {
        return KconfigComparison.toNumber(text, node instanceof KconfigHexNode);
    }

    private static LiteralExpression reference(KconfigNode node) {
        return reference(node.getName());
    }

    private static LiteralExpression reference(String name) {
        return new LiteralExpression(
                (VariableReference) TraVarTUtils.createLiteral(name).getReference());
    }

    public static boolean containsComparison(Constraint constraint) {
        return constraint instanceof ExpressionConstraint
                || constraint.getConstraintSubParts().stream().anyMatch(KconfigNumbersAndTexts::containsComparison);
    }

    /** Returns all constraints that do not come from the value of a number or text (see {@link #addConstraints}). */
    public static List<Constraint> withoutValues(final FeatureModel fm, final KconfigGraph graph) {
        return new ArrayList<>(fm.getConstraints().stream()
                .filter(c -> !containsComparison(c) || !isValue(c) && isSupported(c, graph))
                .toList());
    }

    /** Such a constraint starts with the symbol whose value it decides: <code>N &amp; A =&gt; N == 5</code>. */
    private static boolean isValue(Constraint constraint) {
        return constraint instanceof ImplicationConstraint i
                && comparisons(i.getRight()).stream()
                        .anyMatch(c -> !c.getReferences().isEmpty() // For example len(S) > 2
                                && literals(i.getLeft())
                                        .contains(c.getReferences().getFirst().getIdentifier()));
    }

    private static List<String> literals(Constraint constraint) {
        return constraint instanceof LiteralConstraint literal
                ? List.of(TraVarTUtils.getLiteralName(literal))
                : constraint.getConstraintSubParts().stream()
                        .flatMap(p -> literals(p).stream())
                        .toList();
    }

    private static List<ExpressionConstraint> comparisons(Constraint constraint) {
        return constraint instanceof ExpressionConstraint comparison
                ? List.of(comparison)
                : constraint.getConstraintSubParts().stream()
                        .flatMap(p -> comparisons(p).stream())
                        .toList();
    }

    private static boolean isSupported(Constraint constraint, KconfigGraph graph) {
        boolean isSupported = comparisons(constraint).stream()
                .allMatch(c -> toComparison(c, graph).isPresent());
        if (!isSupported) {
            LOGGER.warn("Kconfig cannot express {}, the constraint is left out", constraint);
        }
        return isSupported;
    }

    /**
     * Creates the UVL constraint for a formula. In Kconfig, a number or text without
     * a value is the same as an empty text, which comes before every other value. So
     * <code>N=5</code> becomes <code>N &amp; N == 5</code>, but <code>N&lt;5</code>
     * becomes <code>!N | N &lt; 5</code>.
     */
    public static Constraint toConstraint(final Formula formula) {
        return replaceParts(
                TraVarTUtils.buildConstraintFromFormula(formula),
                part -> part instanceof LiteralConstraint literal
                        ? KconfigComparison.of(formula.factory().variable(TraVarTUtils.getLiteralName(literal)))
                                .map(KconfigNumbersAndTexts::toConstraint)
                        : Optional.empty());
    }

    private static Constraint toConstraint(KconfigComparison comparison) {
        String name = comparison.left();
        LiteralExpression left = reference(name);
        if (comparison.isText()) {
            String text = comparison.right().replaceAll("\\\\(.)", "$1");
            Constraint isEqual =
                    new EqualEquationConstraint(left, new StringExpression(KconfigPrompts.toUvlText(text)));
            return text.isEmpty()
                    ? orMissing(name, isEqual)
                    : new AndConstraint(TraVarTUtils.createLiteral(name), isEqual);
        }
        boolean isTrueForMissing = comparison.operator().startsWith("<");
        Optional<Integer> number = KconfigComparison.toNumber(comparison.right(), false);
        if (number.isPresent()) {
            Constraint compared = compare(left, comparison.operator(), new NumberExpression(number.get()));
            return isTrueForMissing
                    ? orMissing(name, compared)
                    : new AndConstraint(TraVarTUtils.createLiteral(name), compared);
        }
        String other = comparison.right();
        Constraint bothThere = new AndConstraint(
                TraVarTUtils.createLiteral(name),
                TraVarTUtils.createLiteral(other),
                compare(left, comparison.operator(), reference(other)));
        return switch (comparison.operator()) {
            case "<" ->
                new OrConstraint(new AndConstraint(missing(name), TraVarTUtils.createLiteral(other)), bothThere);
            case "<=" -> orMissing(name, bothThere);
            case ">" ->
                new OrConstraint(new AndConstraint(TraVarTUtils.createLiteral(name), missing(other)), bothThere);
            case ">=" -> orMissing(other, bothThere);
            default -> new OrConstraint(new AndConstraint(missing(name), missing(other)), bothThere);
        };
    }

    private static Constraint missing(String name) {
        return new NotConstraint(TraVarTUtils.createLiteral(name));
    }

    private static Constraint orMissing(String name, Constraint constraint) {
        return new OrConstraint(missing(name), constraint);
    }

    private static Constraint compare(Expression left, String operator, Expression right) {
        return switch (operator) {
            case "<" -> new LowerEquationConstraint(left, right);
            case "<=" -> new LowerEqualsEquationConstraint(left, right);
            case ">" -> new GreaterEquationConstraint(left, right);
            case ">=" -> new GreaterEqualsEquationConstraint(left, right);
            default -> new EqualEquationConstraint(left, right);
        };
    }

    /** The way back: builds the formula for a constraint, see {@link #toConstraint(Formula)}. */
    public static Formula toFormula(final Constraint constraint, final KconfigGraph graph, final FormulaFactory f) {
        if (!containsComparison(constraint)) {
            return TraVarTUtils.buildFormulaFromConstraint(constraint, f);
        }
        Constraint withNames = replaceParts(
                constraint.clone(),
                part -> part instanceof ExpressionConstraint comparison
                        ? toComparison(comparison, graph)
                                .map(c -> comparison instanceof NotEqualsEquationConstraint
                                        ? new NotConstraint(TraVarTUtils.createLiteral(c.toString()))
                                        : TraVarTUtils.createLiteral(c.toString()))
                        : Optional.empty());
        Formula result = TraVarTUtils.buildFormulaFromConstraint(withNames, f);
        // In Kconfig, a comparison already includes that the symbol has a value
        for (var variable : result.variables()) {
            for (String symbol : KconfigComparison.of(variable)
                    .map(KconfigComparison::symbols)
                    .orElse(List.of())) {
                result = result.substitute(f.variable(symbol), f.verum());
            }
        }
        return result;
    }

    private static Optional<KconfigComparison> toComparison(ExpressionConstraint constraint, KconfigGraph graph) {
        if (!(constraint.getLeft() instanceof LiteralExpression left)) {
            return constraint.getRight() instanceof LiteralExpression
                    ? toComparison(mirror(constraint), graph)
                    : Optional.empty();
        }
        String name = left.getContent().getIdentifier();
        String operator =
                switch (constraint) {
                    case LowerEquationConstraint c -> "<";
                    case LowerEqualsEquationConstraint c -> "<=";
                    case GreaterEquationConstraint c -> ">";
                    case GreaterEqualsEquationConstraint c -> ">=";
                    default -> KconfigComparison.EQUAL;
                };
        return Optional.ofNullable(
                switch (constraint.getRight()) {
                    case NumberExpression number ->
                        KconfigComparison.ofNumber(
                                name,
                                operator,
                                (int) number.getNumber(),
                                graph.nodes().get(name));
                    case StringExpression text ->
                        new KconfigComparison(
                                name, operator, text.getString().strip().replaceAll("([\\\\\"])", "\\\\$1"), true);
                    case LiteralExpression right ->
                        new KconfigComparison(name, operator, right.getContent().getIdentifier(), false);
                    default -> null;
                });
    }

    /** <code>5 &lt; N</code> becomes <code>N &gt; 5</code>. */
    private static ExpressionConstraint mirror(ExpressionConstraint constraint) {
        Expression left = constraint.getRight();
        Expression right = constraint.getLeft();
        return switch (constraint) {
            case LowerEquationConstraint c -> new GreaterEquationConstraint(left, right);
            case LowerEqualsEquationConstraint c -> new GreaterEqualsEquationConstraint(left, right);
            case GreaterEquationConstraint c -> new LowerEquationConstraint(left, right);
            case GreaterEqualsEquationConstraint c -> new LowerEqualsEquationConstraint(left, right);
            case NotEqualsEquationConstraint c -> new NotEqualsEquationConstraint(left, right);
            default -> new EqualEquationConstraint(left, right);
        };
    }

    /** Replaces all comparisons in a constraint, also in the constraint itself. */
    public static Constraint replaceComparisons(
            final Constraint constraint, final Function<ExpressionConstraint, Constraint> replacement) {
        return replaceParts(
                constraint,
                part -> part instanceof ExpressionConstraint comparison
                        ? Optional.of(replacement.apply(comparison))
                        : Optional.empty());
    }

    /** Replaces parts of a constraint, also in the constraint itself. */
    private static Constraint replaceParts(
            Constraint constraint, Function<Constraint, Optional<Constraint>> replacement) {
        Optional<Constraint> other = replacement.apply(constraint);
        if (other.isPresent()) {
            return other.get();
        }
        for (Constraint part : List.copyOf(constraint.getConstraintSubParts())) {
            Constraint changed = replaceParts(part, replacement);
            if (changed != part) {
                constraint.replaceConstraintSubPart(part, changed);
            }
        }
        return constraint;
    }
}
