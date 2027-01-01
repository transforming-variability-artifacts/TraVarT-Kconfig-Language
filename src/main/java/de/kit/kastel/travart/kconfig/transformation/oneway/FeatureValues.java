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

import at.jku.cps.travart.core.helpers.TraVarTUtils;
import de.kit.kastel.travart.kconfig.model.KconfigGraph;
import de.kit.kastel.travart.kconfig.model.KconfigNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigHexNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigIntNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigStringNode;
import de.kit.kastel.travart.kconfig.parser.KconfigComparison;
import de.kit.kastel.travart.kconfig.transformation.KconfigNames;
import de.kit.kastel.travart.kconfig.transformation.KconfigNumbersAndTexts;
import de.vill.model.constraint.Constraint;
import de.vill.model.constraint.EqualEquationConstraint;
import de.vill.model.constraint.ExpressionConstraint;
import de.vill.model.constraint.GreaterEqualsEquationConstraint;
import de.vill.model.constraint.GreaterEquationConstraint;
import de.vill.model.constraint.LowerEqualsEquationConstraint;
import de.vill.model.constraint.LowerEquationConstraint;
import de.vill.model.constraint.NotEqualsEquationConstraint;
import de.vill.model.expression.Expression;
import de.vill.model.expression.LiteralExpression;
import de.vill.model.expression.NumberExpression;
import de.vill.model.expression.StringExpression;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.logicng.formulas.FType;
import org.logicng.formulas.Formula;
import org.logicng.formulas.FormulaFactory;
import org.logicng.formulas.Literal;
import org.logicng.formulas.Variable;

/**
 * The values of Integer and String features in the constraints. Every comparison
 * is replaced by variables with only two meanings:
 * <ul>
 * <li>a number is at most as large as another one: <code>N &lt;= 5</code>,
 * <code>N &lt;= M</code></li>
 * <li>a text is equal to another one: <code>S == 'a'</code>,
 * <code>S == T</code></li>
 * </ul>
 * For example, <code>N == 5</code> becomes <code>N &lt;= 5 &amp; !(N &lt;= 4)</code>.
 * So a solver only needs a few simple {@link #rules()} to know which comparisons
 * can be met together.
 */
final class FeatureValues {

    private static final Logger LOGGER = LogManager.getLogger();

    /**
     * What a variable means.
     *
     * @param left   the feature with the number or text
     * @param right  the other feature, or null
     * @param number the number on the right side, or null
     * @param text   the text on the right side, or null
     */
    record Comparison(String left, String right, Long number, String text) {

        /** Returns the features whose value is compared. */
        List<String> features() {
            return Stream.of(left, right).filter(x -> x != null).toList();
        }
    }

    private final Map<String, KconfigNode> symbols;
    private final KconfigNames names;
    private final FormulaFactory f;
    private final Map<Comparison, Variable> variables = new LinkedHashMap<>();
    private final Map<String, Comparison> comparisons = new HashMap<>();

    /** @param symbols the symbols for the numbers and texts, with the name of their feature */
    FeatureValues(Map<String, KconfigNode> symbols, KconfigNames names, FormulaFactory f) {
        this.symbols = symbols;
        this.names = names;
        this.f = f;
    }

    /**
     * Returns a copy of the graph in which the numbers and texts have their real type.
     * In the original graph, they are bool symbols until the end of the transformation.
     */
    static KconfigGraph addTo(KconfigGraph graph, Map<String, KconfigNode> symbols) {
        Map<String, KconfigNode> nodes = new HashMap<>(graph.nodes());
        nodes.putAll(symbols);
        return new KconfigGraph(nodes, graph.dependencies());
    }

    Map<String, KconfigNode> symbols() {
        return symbols;
    }

    /** Returns the meaning of a variable, or nothing if it is a feature. */
    Optional<Comparison> comparison(String variable) {
        return Optional.ofNullable(comparisons.get(variable));
    }

    /**
     * Builds the formula for a constraint. A comparison is only met if its features
     * are selected.
     *
     * @return nothing if Kconfig cannot compare the values
     */
    Optional<Formula> toFormula(Constraint constraint) {
        Map<Variable, Formula> replacements = new LinkedHashMap<>();
        boolean[] isSupported = {true};
        Constraint withNames = KconfigNumbersAndTexts.replaceComparisons(constraint.clone(), comparison -> {
            Optional<Formula> formula = toFormula(comparison);
            isSupported[0] &= formula.isPresent();
            String name = "comparison " + replacements.size();
            replacements.put(f.variable(name), formula.orElse(f.verum()));
            return TraVarTUtils.createLiteral(name);
        });
        if (!isSupported[0]) {
            LOGGER.warn("Kconfig cannot express {}, the constraint is left out", constraint);
            return Optional.empty();
        }
        Formula result = TraVarTUtils.buildFormulaFromConstraint(withNames, f);
        for (var replacement : replacements.entrySet()) {
            result = result.substitute(replacement.getKey(), replacement.getValue());
        }
        return Optional.of(result);
    }

    private Optional<Formula> toFormula(ExpressionConstraint constraint) {
        Expression left = constraint.getLeft();
        Expression right = constraint.getRight();
        Optional<Formula> values =
                switch (constraint) {
                    case LowerEqualsEquationConstraint c -> atMost(left, right);
                    case GreaterEqualsEquationConstraint c -> atMost(right, left);
                    case LowerEquationConstraint c -> atMost(right, left).map(Formula::negate);
                    case GreaterEquationConstraint c -> atMost(left, right).map(Formula::negate);
                    case EqualEquationConstraint c -> equal(left, right);
                    case NotEqualsEquationConstraint c -> equal(left, right);
                    default -> Optional.empty();
                };
        return values.map(v -> {
            Formula result = f.and(
                    v,
                    f.and(Stream.of(left, right)
                            .filter(LiteralExpression.class::isInstance)
                            .map(e -> f.variable(nameOf(e)))
                            .toList()));
            return constraint instanceof NotEqualsEquationConstraint ? result.negate() : result;
        });
    }

    private static String nameOf(Expression expression) {
        return expression instanceof LiteralExpression e ? e.getContent().getIdentifier() : null;
    }

    private boolean isNumber(Expression expression) {
        return symbols.get(nameOf(expression)) instanceof KconfigIntNode;
    }

    private boolean isText(Expression expression) {
        return symbols.get(nameOf(expression)) instanceof KconfigStringNode;
    }

    private Optional<Formula> atMost(Expression left, Expression right) {
        if (isNumber(left) && isNumber(right)) {
            return Optional.of(atMost(nameOf(left), nameOf(right)));
        }
        if (isNumber(left) && right instanceof NumberExpression number) {
            return Optional.of(atMost(nameOf(left), (long) Math.floor(number.getNumber())));
        }
        if (isNumber(right) && left instanceof NumberExpression number) {
            return Optional.of(atMost(nameOf(right), (long) Math.ceil(number.getNumber()) - 1)
                    .negate());
        }
        return Optional.empty();
    }

    private Optional<Formula> equal(Expression left, Expression right) {
        if (isText(right) && !isText(left)) {
            return equal(right, left);
        }
        if (isText(left) && isText(right)) {
            return Optional.of(equal(nameOf(left), nameOf(right)));
        }
        if (isText(left) && right instanceof StringExpression text) {
            // UVL cannot write an empty text, see KconfigPrompts.toUvlText
            return Optional.of(equalText(nameOf(left), text.getString().strip()));
        }
        return atMost(left, right).flatMap(l -> atMost(right, left).map(r -> f.and(l, r)));
    }

    Formula atMost(String left, String right) {
        return left.equals(right) ? f.verum() : variable(new Comparison(left, right, null, null), left + "<=" + right);
    }

    Formula atMost(String left, long number) {
        if (number < 0 && symbols.get(left) instanceof KconfigHexNode) {
            return f.falsum();
        }
        return variable(new Comparison(left, null, number, null), left + "<=" + number);
    }

    Formula equal(String left, String right) {
        if (left.equals(right)) {
            return f.verum();
        }
        String first = left.compareTo(right) < 0 ? left : right;
        String second = first.equals(left) ? right : left;
        return variable(new Comparison(first, second, null, null), first + "=" + second);
    }

    Formula equalText(String left, String text) {
        return variable(new Comparison(left, null, null, text), left + "=\"" + text + "\"");
    }

    private Variable variable(Comparison comparison, String name) {
        comparisons.put(name, comparison);
        return variables.computeIfAbsent(comparison, c -> f.variable(name));
    }

    boolean isNumber(String feature) {
        return symbols.get(feature) instanceof KconfigIntNode;
    }

    /**
     * Leaves out what other parts of the clause contain: <code>N &lt;= 3 | N &lt;= 5</code>
     * is the same as <code>N &lt;= 5</code>.
     *
     * @return nothing if the clause is always true, for example <code>N &lt;= 5 | N &gt; 3</code>
     */
    Optional<Set<Literal>> simplify(Set<Literal> clause) {
        Set<Literal> result = new LinkedHashSet<>(clause);
        for (Literal first : clause) {
            for (Literal second : clause) {
                Comparison a = comparisons.get(first.name());
                Comparison b = comparisons.get(second.name());
                if (a == null || b == null || a.number == null || b.number == null || !a.left.equals(b.left)) {
                    continue;
                }
                if (first.phase() && !second.phase() && a.number >= b.number) {
                    return Optional.empty();
                }
                if (first.phase() == second.phase()
                        && first.phase() == a.number < b.number
                        && !a.number.equals(b.number)) {
                    result.remove(first);
                }
            }
        }
        return Optional.of(result);
    }

    /** Returns what is always true for the comparisons, for example <code>N &lt;= 3</code> implies <code>N &lt;= 5</code>. */
    List<Formula> rules() {
        List<Formula> result = new ArrayList<>();
        List<Comparison> all = List.copyOf(variables.keySet());
        for (Comparison a : all) {
            for (Comparison b : all) {
                if (a != b) {
                    addRule(a, b, result);
                }
            }
        }
        return result;
    }

    private void addRule(Comparison a, Comparison b, List<Formula> rules) {
        Variable first = variables.get(a);
        Variable second = variables.get(b);
        boolean isSameLeft = a.left.equals(b.left);
        if (a.right == null) {
            if (isSameLeft && a.number != null && b.number != null && a.number < b.number) {
                rules.add(f.implication(first, second));
            } else if (isSameLeft && a.text != null && b.text != null) {
                rules.add(f.or(first.negate(), second.negate()));
            }
            return;
        }
        if (!isNumber(a.left)) {
            addRuleForTexts(a, b, rules);
            return;
        }
        // a is N <= M
        if (b.right != null) {
            if (a.left.equals(b.right) && a.right.equals(b.left)) {
                rules.add(f.or(first, second));
            } else if (a.right.equals(b.left)) {
                Variable both = variables.get(new Comparison(a.left, b.right, null, null));
                if (both != null) {
                    rules.add(f.implication(f.and(first, second), both));
                }
            }
        } else if (b.number != null && a.right.equals(b.left)) {
            for (Comparison c : variables.keySet()) {
                if (c.right == null && c.number != null && c.left.equals(a.left)) {
                    if (c.number >= b.number) {
                        rules.add(f.implication(f.and(first, second), variables.get(c)));
                    }
                    if (c.number <= b.number + 1) {
                        // Otherwise M is less than N
                        rules.add(f.implication(f.and(first.negate(), variables.get(c)), second));
                    }
                }
            }
        }
    }

    private void addRuleForTexts(Comparison a, Comparison b, List<Formula> rules) {
        for (String same : a.features()) {
            String other = same.equals(a.left) ? a.right : a.left;
            if (b.features().contains(same) && !b.features().contains(other)) {
                String third = b.right == null ? null : same.equals(b.left) ? b.right : b.left;
                Variable both = variables.get(
                        third == null
                                ? new Comparison(other, null, null, b.text)
                                : new Comparison(
                                        other.compareTo(third) < 0 ? other : third,
                                        other.compareTo(third) < 0 ? third : other,
                                        null,
                                        null));
                if (both != null) {
                    rules.add(f.implication(f.and(variables.get(a), variables.get(b)), both));
                }
            }
        }
    }

    /** Writes all comparisons in the syntax of Kconfig, with the names of the symbols. */
    Formula toKconfig(Formula formula) {
        if (formula.variables().stream().noneMatch(v -> comparisons.containsKey(v.name()))) {
            return formula;
        }
        Formula nnf = formula.nnf();
        return switch (nnf.type()) {
            case LITERAL -> toKconfig((Literal) nnf);
            case AND -> f.and(toKconfig(nnf.stream().toList(), true));
            case OR -> f.or(toKconfig(nnf.stream().toList(), false));
            default -> nnf;
        };
    }

    /** Two parts such as <code>N &lt;= 5 &amp; !(N &lt;= 4)</code> become <code>N=5</code> again. */
    private List<Formula> toKconfig(List<Formula> parts, boolean isAnd) {
        List<Formula> result = new ArrayList<>();
        Set<Formula> used = new HashSet<>();
        for (Formula part : parts) {
            if (used.contains(part)) {
                continue;
            }
            Optional<Formula> other = Optional.empty();
            if (part.type() == FType.LITERAL) {
                Literal literal = (Literal) part;
                other = other(literal, isAnd).filter(parts::contains).filter(o -> !used.contains(o));
                other.ifPresent(o -> result.add(equalNumber(literal, (Literal) o, isAnd)));
            }
            if (other.isPresent()) {
                used.add(other.get());
            } else {
                result.add(toKconfig(part));
            }
        }
        return result;
    }

    /** Returns the part that says "equal" (or "not equal") together with this one. */
    private Optional<Formula> other(Literal literal, boolean isAnd) {
        Comparison c = comparisons.get(literal.name());
        if (c == null || c.text != null || !isNumber(c.left)) {
            return Optional.empty();
        }
        if (c.right != null) {
            Variable other = variables.get(new Comparison(c.right, c.left, null, null));
            return literal.phase() == isAnd
                    ? Optional.ofNullable(other).map(o -> f.literal(o.name(), literal.phase()))
                    : Optional.empty();
        }
        long number = literal.phase() == isAnd ? c.number - 1 : c.number + 1;
        return Optional.ofNullable(variables.get(new Comparison(c.left, null, number, null)))
                .map(o -> f.literal(o.name(), !literal.phase()));
    }

    private Formula equalNumber(Literal literal, Literal other, boolean isEqual) {
        Comparison c = comparisons.get(literal.name());
        Variable result = c.right != null
                ? kconfig(c.left, KconfigComparison.EQUAL, c.right)
                : kconfig(c.left, KconfigComparison.EQUAL, Math.max(c.number, comparisons.get(other.name()).number));
        return f.literal(result.name(), isEqual);
    }

    private Formula toKconfig(Literal literal) {
        Comparison c = comparisons.get(literal.name());
        if (c == null) {
            return literal;
        }
        if (!isNumber(c.left)) {
            Variable equal = c.right != null
                    ? kconfig(c.left, KconfigComparison.EQUAL, c.right)
                    : f.variable(
                            new KconfigComparison(names.ofValue(c.left), KconfigComparison.EQUAL, escape(c.text), true)
                                    .toString());
            return f.literal(equal.name(), literal.phase());
        }
        String operator = literal.phase() ? "<=" : ">";
        return c.right != null ? kconfig(c.left, operator, c.right) : kconfig(c.left, operator, c.number);
    }

    static String escape(String text) {
        return text.replaceAll("([\\\\\"])", "\\\\$1");
    }

    private Variable kconfig(String left, String operator, String right) {
        return f.variable(new KconfigComparison(names.ofValue(left), operator, names.ofValue(right), false).toString());
    }

    private Variable kconfig(String left, String operator, long number) {
        return f.variable(KconfigComparison.ofNumber(names.ofValue(left), operator, inLimits(number), symbols.get(left))
                .toString());
    }

    private static int inLimits(long number) {
        return Math.clamp(number, Integer.MIN_VALUE, Integer.MAX_VALUE);
    }

    /** Writes several conditions that all have to be met. */
    List<Formula> toKconfig(Collection<List<Literal>> conditions) {
        List<Formula> result = new ArrayList<>();
        List<Set<Literal>> open = new ArrayList<>(conditions.stream()
                .map(c -> (Set<Literal>) new LinkedHashSet<>(c))
                .toList());
        while (!open.isEmpty()) {
            Set<Literal> condition = open.removeFirst();
            result.add(mergeWithOther(condition, open).orElseGet(() -> toKconfig(f.or(condition))));
        }
        return result;
    }

    /** <code>A | N &lt;= 5</code> and <code>A | !(N &lt;= 4)</code> become <code>A | N=5</code>. */
    private Optional<Formula> mergeWithOther(Set<Literal> condition, List<Set<Literal>> open) {
        for (Literal literal : condition) {
            Optional<Formula> other = other(literal, true);
            if (other.isPresent()) {
                Set<Literal> rest = new LinkedHashSet<>(condition);
                rest.remove(literal);
                Set<Literal> second = new LinkedHashSet<>(rest);
                second.add((Literal) other.get());
                if (open.remove(second)) {
                    return Optional.of(f.or(toKconfig(f.or(rest)), equalNumber(literal, (Literal) other.get(), true)));
                }
            }
        }
        return Optional.empty();
    }
}
