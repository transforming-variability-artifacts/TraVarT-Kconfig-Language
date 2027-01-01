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

import at.jku.cps.travart.core.factory.impl.CoreModelFactory;
import at.jku.cps.travart.core.helpers.TraVarTUtils;
import de.kit.kastel.travart.kconfig.model.KconfigGraph;
import de.kit.kastel.travart.kconfig.model.KconfigNode;
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigBooleanChoice;
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigChoice;
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigTristateChoice;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigBooleanNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigModuleNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigTristateNode;
import de.kit.kastel.travart.kconfig.parser.KconfigComparison;
import de.kit.kastel.travart.kconfig.parser.KconfigExpressions;
import de.vill.model.Feature;
import de.vill.model.FeatureModel;
import de.vill.model.Group;
import de.vill.model.Group.GroupType;
import de.vill.model.constraint.AndConstraint;
import de.vill.model.constraint.Constraint;
import de.vill.model.constraint.EquivalenceConstraint;
import de.vill.model.constraint.ImplicationConstraint;
import de.vill.model.constraint.LiteralConstraint;
import de.vill.model.constraint.NotConstraint;
import de.vill.model.constraint.OrConstraint;
import de.vill.model.constraint.ParenthesisConstraint;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Predicate;
import java.util.stream.Stream;
import org.apache.commons.collections4.ListValuedMap;
import org.apache.commons.collections4.multimap.ArrayListValuedHashMap;
import org.apache.commons.lang3.tuple.MutablePair;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.logicng.formulas.FType;
import org.logicng.formulas.Formula;
import org.logicng.formulas.FormulaFactory;
import org.logicng.formulas.Implication;
import org.logicng.formulas.Literal;
import org.logicng.formulas.Not;
import org.logicng.formulas.Variable;

/**
 * The value <code>m</code> of tristate symbols. The feature <code>A</code> is
 * selected for <code>m</code> and <code>y</code>, and the optional feature
 * <code>A_MODULE</code> below it only for <code>m</code>. Linux uses the same name
 * in its C code.
 * <p>
 * Kconfig only allows <code>m</code> if the symbol <code>MODULES</code> is
 * selected. If the file does not define it, a tristate symbol is the same as a
 * bool symbol, and there are no such features.
 * </p>
 */
public final class KconfigModules {

    /** The symbol that allows the value <code>m</code>, if no symbol has the line <code>modules</code>. */
    private static final String MODULES = "MODULES";
    /** Stores the line <code>modules</code>. */
    public static final String OPTION_ATTRIBUTE = "modules";
    /** Marks the additional features. */
    public static final String ATTRIBUTE = "module";

    /**
     * The round trip stores the conditions that use the constant <code>m</code> or
     * compare a tristate symbol. The constraint is not enough for them: for example,
     * <code>!A</code> and <code>A!=y</code> are both not met for <code>y</code>, but
     * only the first one has the value <code>m</code> for <code>m</code>. It also
     * stores <code>depends on n</code> of a symbol without a prompt.
     */
    public static final String DEPENDS_ON_ATTRIBUTE = "dependsOn";

    public static final String SELECT_ATTRIBUTE = "select";

    private static final String SUFFIX = "_MODULE";
    /** Changes a name that the file already uses. */
    private static final String UNUSED = "_";

    private static final String IF = " if ";

    private static final Logger LOGGER = LogManager.getLogger();

    /** The smallest value that a condition needs to have. */
    public enum Level {
        /** The value <code>m</code> or <code>y</code>. This is enough to select a feature. */
        MODULE,
        /** Only the value <code>y</code>. */
        YES
    }

    private KconfigModules() {}

    /**
     * Returns a copy of the graph with a node for the value <code>m</code> of every
     * tristate symbol. All conditions of the copy are true for <code>m</code> and
     * <code>y</code>.
     */
    public static KconfigGraph addTo(final KconfigGraph graph) {
        Map<String, KconfigNode> nodes = new LinkedHashMap<>(graph.nodes());
        if (isAllowed(graph)) {
            for (KconfigNode node : graph.nodes().values()) {
                // In a choice of bool symbols, there is no value m
                if (node instanceof KconfigTristateNode symbol
                        && !(node.getEnclosingNode() instanceof KconfigBooleanChoice)) {
                    String name = node.getName() + SUFFIX;
                    while (nodes.containsKey(name)) {
                        name += UNUSED;
                    }
                    nodes.put(name, new KconfigModuleNode(name, symbol));
                }
            }
        } else if (graph.nodes().values().stream().anyMatch(KconfigTristateNode.class::isInstance)) {
            LOGGER.warn(
                    "The file does not define the symbol {}. As in Kconfig, its tristate symbols cannot be m", MODULES);
        }
        KconfigEmptyNumbers.addTo(new KconfigGraph(nodes, graph.dependencies()));
        ListValuedMap<KconfigNode, MutablePair<Formula, Boolean>> dependencies = new ArrayListValuedHashMap<>();
        KconfigGraph result = new KconfigGraph(nodes, dependencies);
        graph.dependencies()
                .keySet()
                .forEach(node -> graph.dependencies().get(node).forEach(d -> {
                    Formula condition =
                            d.getRight() ? selectAt(d.getLeft(), result) : at(Level.MODULE, d.getLeft(), result);
                    // For example "depends on !m"
                    if (condition.type() != FType.TRUE) {
                        dependencies.put(node, MutablePair.of(condition, d.getRight()));
                    }
                }));
        return result;
    }

    /** Returns whether a symbol can have the value <code>m</code> in this file. */
    public static boolean isAllowed(final KconfigGraph graph) {
        return findModules(graph).isPresent();
    }

    /** Returns the name of the symbol that allows the value <code>m</code>. */
    public static Optional<String> findModules(final KconfigGraph graph) {
        return graph.nodes().values().stream()
                .filter(n -> n instanceof KconfigBooleanNode symbol && symbol.getModulesOption() != null)
                .map(KconfigNode::getName)
                .findFirst()
                .or(() -> graph.nodes().get(MODULES) instanceof KconfigBooleanNode
                        ? Optional.of(MODULES)
                        : Optional.empty());
    }

    /** Returns when the value <code>m</code> is allowed. */
    public static Formula modules(final KconfigGraph graph, final FormulaFactory f) {
        return findModules(graph).<Formula>map(f::variable).orElse(f.falsum());
    }

    private static Formula selectAt(Formula selects, KconfigGraph graph) {
        FormulaFactory f = selects.factory();
        return f.and(KconfigExpressions.splitSelects(selects).stream()
                .map(s -> f.implication(at(Level.MODULE, s.condition(), graph), s.symbol()))
                .toList());
    }

    /** Returns when a symbol has the value <code>m</code>. */
    private static Formula isModule(String symbol, KconfigGraph graph, FormulaFactory f) {
        String name = symbol + SUFFIX;
        while (graph.nodes().containsKey(name)) {
            if (graph.nodes().get(name) instanceof KconfigModuleNode module
                    && module.getSymbol().getName().equals(symbol)) {
                return f.variable(name);
            }
            name += UNUSED;
        }
        return f.falsum();
    }

    /**
     * Returns when a condition has at least this value. In Kconfig, <code>&amp;&amp;</code>
     * is the lower and <code>||</code> the higher one of two values, and
     * <code>!m</code> is <code>m</code>.
     *
     * @param condition a condition as it is written in the file
     * @param graph     the graph of {@link #addTo(KconfigGraph)}. In other graphs, no
     *                  symbol has the value <code>m</code>
     */
    public static Formula at(final Level level, final Formula condition, final KconfigGraph graph) {
        if (condition.variables().stream().noneMatch(v -> canBeModule(v, graph))) {
            return condition;
        }
        FormulaFactory f = condition.factory();
        Level opposite = level == Level.YES ? Level.MODULE : Level.YES;
        return switch (condition.type()) {
            case LITERAL -> {
                Literal literal = (Literal) condition;
                yield literal.phase()
                        ? symbolAt(level, literal.variable(), graph)
                        : f.not(at(opposite, literal.variable(), graph));
            }
            case NOT -> f.not(at(opposite, ((Not) condition).operand(), graph));
            case AND -> f.and(condition.stream().map(c -> at(level, c, graph)).toList());
            case OR -> f.or(condition.stream().map(c -> at(level, c, graph)).toList());
            case IMPL ->
                f.implication(
                        at(opposite, ((Implication) condition).left(), graph),
                        at(level, ((Implication) condition).right(), graph));
            default -> at(level, condition.nnf(), graph);
        };
    }

    private static boolean canBeModule(Variable name, KconfigGraph graph) {
        return usesValue(name, graph)
                || KconfigComparison.of(name)
                        .filter(c -> KconfigEmptyNumbers.isNeeded(c, graph))
                        .isPresent()
                || isModule(name.name(), graph, name.factory()).type() != FType.FALSE;
    }

    /** Checks for the constant <code>m</code> and comparisons with tristate symbols. */
    private static boolean usesValue(Variable name, KconfigGraph graph) {
        return KconfigExpressions.MODULE.equals(name.name())
                || KconfigComparison.of(name).filter(c -> c.isTristate(graph)).isPresent();
    }

    private static Formula symbolAt(Level level, Variable name, KconfigGraph graph) {
        FormulaFactory f = name.factory();
        if (KconfigExpressions.MODULE.equals(name.name())) {
            // Kconfig replaces "m" by "m && MODULES" in a condition
            return level == Level.MODULE ? modules(graph, f) : f.falsum();
        }
        Optional<KconfigComparison> comparison = KconfigComparison.of(name);
        if (comparison.isPresent()) {
            // The result is never m
            return comparison.get().isTristate(graph)
                    ? isEqual(comparison.get(), graph, f)
                    : KconfigEmptyNumbers.compare(comparison.get(), graph, f);
        }
        if (level == Level.YES
                && isAllowed(graph)
                && graph.nodes().get(name.name()) instanceof KconfigTristateChoice choice) {
            return f.or(choice.getContents().stream()
                    .map(s -> symbolAt(level, f.variable(s.getName()), graph))
                    .toList());
        }
        return level == Level.YES ? f.and(name, isModule(name.name(), graph, f).negate()) : name;
    }

    private static Formula isEqual(KconfigComparison comparison, KconfigGraph graph, FormulaFactory f) {
        Variable symbol = f.variable(comparison.left());
        String value = comparison.right();
        if (graph.nodes().containsKey(value)) {
            return f.and(
                    KconfigComparison.isSame(symbol, f.variable(value)),
                    KconfigComparison.isSame(isModule(comparison.left(), graph, f), isModule(value, graph, f)));
        }
        if (KconfigExpressions.MODULE.equals(value)) {
            return isModule(comparison.left(), graph, f);
        }
        return KconfigComparison.NO.equals(value) ? symbol.negate() : symbolAt(Level.YES, symbol, graph);
    }

    /**
     * Returns when a symbol is <code>m</code> or <code>y</code> without a decision of the
     * user: because of its default values, or because another symbol implies it. Its
     * <code>depends on</code> lines have to be met too.
     */
    public static Formula valueWithoutUser(final KconfigNode node, final KconfigGraph graph, final FormulaFactory f) {
        List<Formula> implying = new ArrayList<>();
        forEachImplying(
                node,
                graph,
                f,
                (other, condition) ->
                        implying.add(f.and(f.variable(other.getName()), at(Level.MODULE, condition, graph))));
        return f.or(defaultsAt(Level.MODULE, node, graph, f), f.or(implying));
    }

    private static void forEachImplying(
            KconfigNode node, KconfigGraph graph, FormulaFactory f, BiConsumer<KconfigNode, Formula> action) {
        for (KconfigNode other : graph.nodes().values()) {
            other.getImplied().stream()
                    .map(text -> KconfigExpressions.readImply(text, f))
                    .filter(i -> i.symbol().name().equals(node.getName()))
                    .forEach(i -> action.accept(other, KconfigPromptConditions.resolve(i.condition(), graph, f)));
        }
    }

    /**
     * Returns when the default values give at least this value to a symbol. The first
     * default whose condition is <code>m</code> or <code>y</code> is used.
     */
    private static Formula defaultsAt(Level level, KconfigNode node, KconfigGraph graph, FormulaFactory f) {
        Formula result = f.falsum();
        Formula noneBefore = f.verum();
        for (KconfigExpressions.Default option : KconfigExpressions.readDefaultValues(node.getDefaults(), f)) {
            Formula condition = KconfigPromptConditions.resolve(option.condition(), graph, f);
            Formula value = at(level, KconfigPromptConditions.resolve(option.value(), graph, f), graph);
            if (option.isModule()) {
                // Without modules, Kconfig uses y instead
                value = level == Level.MODULE ? f.verum() : modules(graph, f).negate();
            }
            result = f.or(result, f.and(noneBefore, at(level, condition, graph), value));
            noneBefore = f.and(noneBefore, f.not(at(Level.MODULE, condition, graph)));
        }
        return result;
    }

    /**
     * Adds the features for the value <code>m</code>, and the constraints that decide
     * between <code>m</code> and <code>y</code>. They have to be the last ones.
     *
     * @param graph    the graph of {@link #addTo(KconfigGraph)}
     * @param original the graph with the conditions as they are written in the file
     */
    public static void addTo(final FeatureModel fm, final KconfigGraph graph, final KconfigGraph original) {
        FormulaFactory f = KconfigExpressions.createFactory();
        Map<String, List<Formula>> selecting = selectingYes(graph, original, f);
        for (KconfigNode node : graph.nodes().values()) {
            if (node instanceof KconfigModuleNode module) {
                Feature feature = CoreModelFactory.getInstance().createFeature(module.getName());
                TraVarTUtils.addAttribute(feature, ATTRIBUTE, true);
                TraVarTUtils.addToGroup(
                        fm,
                        feature,
                        TraVarTUtils.getFeature(fm, module.getSymbol().getName()),
                        GroupType.OPTIONAL,
                        0);
                addConstraints(
                        fm,
                        module,
                        selecting.getOrDefault(module.getSymbol().getName(), List.of()),
                        graph,
                        original,
                        f);
            }
        }
        if (isAllowed(graph)) {
            graph.nodes().values().stream()
                    .filter(KconfigTristateChoice.class::isInstance)
                    .forEach(c -> addConstraints(fm, (KconfigTristateChoice) c, graph, original, f));
        }
    }

    /**
     * Either one symbol of the choice is <code>y</code>, or any number of them is
     * <code>m</code>. The constraints are not implications, because the way back would
     * read them as <code>depends on</code>.
     */
    private static void addConstraints(
            FeatureModel fm,
            KconfigTristateChoice choice,
            KconfigGraph graph,
            KconfigGraph original,
            FormulaFactory f) {
        List<Formula> symbols = choice.getContents().stream()
                .map(s -> (Formula) f.variable(s.getName()))
                .toList();
        if (!choice.isOptional()) {
            add(fm, f.or(modules(graph, f), f.literal(choice.getName(), false), f.or(symbols)));
        }
        Formula canBeYes = f.and(
                f.and(limits(choice, graph, original, f)),
                at(Level.YES, KconfigPromptConditions.readOriginal(choice, graph, f), graph));
        for (KconfigNode symbol : choice.getContents()) {
            Formula self = f.variable(symbol.getName());
            Formula others = f.or(symbols.stream().filter(s -> !s.equals(self)).toList());
            // A bool symbol can only be y
            add(fm, f.or(self.negate(), isModule(symbol.getName(), graph, f), f.and(canBeYes, others.negate())));
        }
    }

    private static void addConstraints(
            FeatureModel fm,
            KconfigModuleNode module,
            List<Formula> selecting,
            KconfigGraph graph,
            KconfigGraph original,
            FormulaFactory f) {
        KconfigTristateNode symbol = module.getSymbol();
        Variable isModule = f.variable(module.getName());
        Variable self = f.variable(symbol.getName());
        add(fm, f.implication(isModule, modules(graph, f)));

        // The symbol cannot have a higher value than its conditions
        List<Formula> limits = limits(symbol, graph, original, f);
        limits.forEach(c -> add(fm, f.implication(self, f.or(isModule, c))));
        // Nor a lower one than the symbols that select it
        selecting.forEach(s -> add(fm, f.implication(isModule, s.negate())));

        Formula prompt =
                symbol.getPrompt() == null ? f.falsum() : KconfigPromptConditions.readOriginal(symbol, graph, f);
        if (prompt.type() == FType.TRUE) {
            return;
        }
        Formula visible = at(Level.MODULE, prompt, graph);
        Formula visibleForYes = at(Level.YES, prompt, graph);
        if (symbol.getEnclosingNode() instanceof KconfigChoice) {
            // Default values have no effect in a choice
            add(fm, f.implication(self, f.or(isModule, visibleForYes)));
            return;
        }
        List<Formula> implying = new ArrayList<>();
        forEachImplying(
                symbol, graph, f, (other, condition) -> implying.add(isYes(other, condition, graph, original, f)));
        Formula defaultIsYes = f.or(defaultsAt(Level.YES, symbol, graph, f), f.or(implying));
        Formula defaultWithoutUser =
                visible.equals(visibleForYes) ? defaultIsYes : f.and(visible.negate(), defaultIsYes);
        add(fm, f.implication(self, f.or(isModule, visibleForYes, f.or(selecting), defaultWithoutUser)));
        add(
                fm,
                f.implication(
                        isModule,
                        f.or(visible, f.and(defaultIsYes, f.and(limits)).negate())));
    }

    /** The conditions that can be <code>m</code>, of the node and of all menus around it. Returns when they are <code>y</code>. */
    private static List<Formula> limits(KconfigNode node, KconfigGraph graph, KconfigGraph original, FormulaFactory f) {
        List<Formula> result = new ArrayList<>();
        for (KconfigNode current = node; current != null; current = current.getEnclosingNode()) {
            original.dependencies().get(current).stream()
                    .filter(d -> !d.getRight())
                    .map(d -> f.importFormula(d.getLeft()))
                    .filter(c -> !at(Level.MODULE, c, graph).equals(at(Level.YES, c, graph)))
                    .map(c -> at(Level.YES, c, graph))
                    .filter(c -> !result.contains(c))
                    .forEach(result::add);
        }
        return result;
    }

    /** Returns when the value <code>y</code> is selected, by the name of the selected symbol. */
    private static Map<String, List<Formula>> selectingYes(
            KconfigGraph graph, KconfigGraph original, FormulaFactory f) {
        Map<String, List<Formula>> result = new LinkedHashMap<>();
        original.dependencies().entries().stream()
                .filter(d -> d.getValue().getRight())
                .forEach(d -> KconfigExpressions.splitSelects(d.getValue().getLeft())
                        .forEach(s -> result.computeIfAbsent(s.symbol().name(), name -> new ArrayList<>())
                                .add(isYes(d.getKey(), f.importFormula(s.condition()), graph, original, f))));
        return result;
    }

    /**
     * Returns when a <code>select</code> or <code>imply</code> has the value
     * <code>y</code>. In Kconfig, it also has the conditions of its own symbol. For a
     * bool symbol, they can be <code>m</code> although it is <code>y</code>.
     */
    private static Formula isYes(
            KconfigNode symbol, Formula condition, KconfigGraph graph, KconfigGraph original, FormulaFactory f) {
        return f.and(
                at(Level.YES, f.variable(symbol.getName()), graph),
                at(Level.YES, condition, graph),
                symbol instanceof KconfigTristateNode ? f.verum() : f.and(limits(symbol, graph, original, f)));
    }

    private static void add(FeatureModel fm, Formula formula) {
        if (formula.type() != FType.TRUE) {
            TraVarTUtils.addOwnConstraint(fm, KconfigNumbersAndTexts.toConstraint(formula));
        }
    }

    /** Stores the original conditions, see {@link #DEPENDS_ON_ATTRIBUTE}. */
    public static void storeConditions(final FeatureModel fm, final KconfigGraph original) {
        for (KconfigNode node : original.nodes().values()) {
            Feature feature = TraVarTUtils.getFeature(fm, node.getName());
            List<Formula> conditions = original.dependencies().get(node).stream()
                    .filter(d -> !d.getRight())
                    .map(MutablePair::getLeft)
                    .toList();
            if (conditions.stream()
                    .anyMatch(c -> usesValue(c, original) || c.type() == FType.FALSE && node.getPrompt() == null)) {
                // Another condition can have the same constraint, so all of them are stored
                store(
                        feature,
                        DEPENDS_ON_ATTRIBUTE,
                        conditions.stream().map(KconfigExpressions::write).toList());
            }
            store(
                    feature,
                    SELECT_ATTRIBUTE,
                    original.dependencies().get(node).stream()
                            .filter(MutablePair::getRight)
                            .flatMap(d -> KconfigExpressions.splitSelects(d.getLeft()).stream())
                            .filter(s -> usesValue(s.condition(), original))
                            .map(s -> s.symbol().name() + IF + KconfigExpressions.write(s.condition()))
                            .toList());
        }
    }

    private static boolean usesValue(Formula condition, KconfigGraph graph) {
        return condition.variables().stream().anyMatch(v -> usesValue(v, graph));
    }

    private static void store(Feature feature, String attribute, List<String> texts) {
        if (!texts.isEmpty()) {
            TraVarTUtils.addAttribute(
                    feature, attribute, KconfigPrompts.toUvlText(String.join(KconfigDefaults.SEPARATOR, texts)));
        }
    }

    /**
     * The way back: replaces the conditions from the constraints by the original ones.
     *
     * @param nodes the nodes whose conditions are already known
     */
    public static void restoreConditions(
            final FeatureModel fm,
            final KconfigGraph graph,
            final Predicate<KconfigNode> nodes,
            final FormulaFactory f) {
        for (KconfigNode node : graph.nodes().values().stream().filter(nodes).toList()) {
            Feature feature = TraVarTUtils.getFeature(fm, node.getName());
            if (TraVarTUtils.getAttributeValue(feature, DEPENDS_ON_ATTRIBUTE) instanceof String text) {
                restoreDependencies(
                        node,
                        KconfigDefaults.split(text).stream()
                                .map(t -> KconfigExpressions.readCondition(t, f))
                                .toList(),
                        graph);
            }
            if (TraVarTUtils.getAttributeValue(feature, SELECT_ATTRIBUTE) instanceof String text) {
                KconfigDefaults.split(text).stream()
                        .map(t -> t.split(IF, 2))
                        .forEach(t -> restoreSelect(
                                node, f.variable(t[0]), KconfigExpressions.readCondition(t[1], f), graph));
            }
        }
    }

    private static void restoreDependencies(KconfigNode node, List<Formula> originals, KconfigGraph graph) {
        List<MutablePair<Formula, Boolean>> dependencies =
                List.copyOf(graph.dependencies().get(node));
        for (Formula original : originals) {
            Formula expected = at(Level.MODULE, original, graph).nnf();
            // Several conditions can have the same constraint
            List<MutablePair<Formula, Boolean>> same = dependencies.stream()
                    .filter(d -> !d.getRight() && d.getLeft().nnf().equals(expected))
                    .toList();
            same.forEach(d -> graph.dependencies().get(node).removeIf(other -> other == d));
            // There is no constraint for a constant
            if (!same.isEmpty() || expected.isConstantFormula()) {
                graph.dependencies().put(node, MutablePair.of(original, false));
            }
        }
    }

    private static void restoreSelect(KconfigNode node, Variable symbol, Formula original, KconfigGraph graph) {
        FormulaFactory f = symbol.factory();
        Formula expected = at(Level.MODULE, original, graph);
        Optional<MutablePair<Formula, Boolean>> dependency = graph.dependencies().get(node).stream()
                .filter(MutablePair::getRight)
                .findFirst();
        List<KconfigExpressions.Select> selects = new ArrayList<>(dependency
                .map(d -> KconfigExpressions.splitSelects(d.getLeft()))
                .orElse(List.of()));
        Optional<KconfigExpressions.Select> select = selects.stream()
                .filter(s -> s.symbol().equals(symbol) && s.condition().nnf().equals(expected.nnf()))
                .findFirst();
        select.ifPresent(selects::remove);
        if (select.isEmpty() && !expected.isConstantFormula()) {
            return;
        }
        selects.add(new KconfigExpressions.Select(symbol, original));
        Formula all = f.and(selects.stream()
                .map(s -> f.implication(s.condition(), s.symbol()))
                .toList());
        if (dependency.isPresent()) {
            dependency.get().setLeft(all);
        } else {
            graph.dependencies().put(node, MutablePair.of(all, true));
        }
    }

    /**
     * The way back: returns a feature model without the features for the value
     * <code>m</code>. The conditions are the same as in the file again, except for the
     * ones of {@link #restoreConditions}.
     *
     * @param indexAttribute an attribute with the position of a constraint
     */
    public static FeatureModel removeFrom(final FeatureModel fm, final String indexAttribute) {
        Set<String> modules = new HashSet<>();
        Feature root = fm.getRootFeature().clone();
        collectAndRemove(root, modules);
        if (modules.isEmpty()) {
            return fm;
        }
        FeatureModel result = CoreModelFactory.getInstance().create();
        TraVarTUtils.addFeature(result, root);
        TraVarTUtils.setRoot(result, root);
        addAll(result, root);
        List<Integer> newIndexes = new ArrayList<>();
        for (Constraint constraint : TraVarTUtils.getOwnConstraints(fm)) {
            Constraint changed = isLimitOfModule(constraint, fm, modules)
                    ? null
                    : withoutModules(constraint.clone(), modules).constraint();
            newIndexes.add(changed == null ? -1 : result.getOwnConstraints().size());
            if (changed != null) {
                TraVarTUtils.addOwnConstraint(result, changed);
            }
        }
        for (Feature feature : result.getFeatureMap().values()) {
            if (TraVarTUtils.getAttributeValue(feature, indexAttribute) instanceof Number index
                    && index.intValue() >= 0
                    && index.intValue() < newIndexes.size()) {
                TraVarTUtils.addAttribute(feature, indexAttribute, newIndexes.get(index.intValue()));
            }
        }
        return result;
    }

    private static void collectAndRemove(Feature feature, Set<String> modules) {
        for (Group group : List.copyOf(feature.getChildren())) {
            for (Feature child : List.copyOf(group.getFeatures())) {
                if (Boolean.TRUE.equals(TraVarTUtils.getAttributeValue(child, ATTRIBUTE))) {
                    modules.add(child.getFeatureName());
                    group.getFeatures().remove(child);
                } else {
                    collectAndRemove(child, modules);
                }
            }
            if (group.getFeatures().isEmpty()) {
                feature.getChildren().removeIf(g -> g == group);
            }
        }
    }

    private static void addAll(FeatureModel fm, Feature feature) {
        feature.getChildren()
                .forEach(g -> g.getFeatures().forEach(child -> {
                    TraVarTUtils.addFeature(fm, child);
                    addAll(fm, child);
                }));
    }

    /** <code>A =&gt; A_MODULE | B</code> only decides between the values <code>m</code> and <code>y</code>. */
    private static boolean isLimitOfModule(Constraint constraint, FeatureModel fm, Set<String> modules) {
        return constraint instanceof ImplicationConstraint i
                && i.getLeft() instanceof LiteralConstraint symbol
                && alternatives(i.getRight())
                        .filter(modules::contains)
                        .anyMatch(m -> TraVarTUtils.getFeature(fm, m)
                                .getParentFeature()
                                .getFeatureName()
                                .equals(TraVarTUtils.getLiteralName(symbol)));
    }

    private static Stream<String> alternatives(Constraint constraint) {
        return switch (constraint) {
            case LiteralConstraint literal -> Stream.of(TraVarTUtils.getLiteralName(literal));
            case OrConstraint or -> or.getConstraintSubParts().stream().flatMap(KconfigModules::alternatives);
            case ParenthesisConstraint inner -> alternatives(inner.getContent());
            default -> Stream.empty();
        };
    }

    private static List<String> literals(Constraint constraint) {
        return constraint instanceof LiteralConstraint literal
                ? List.of(TraVarTUtils.getLiteralName(literal))
                : constraint.getConstraintSubParts().stream()
                        .flatMap(p -> literals(p).stream())
                        .toList();
    }

    /** A constraint, or a constant if there is no constraint. */
    private record Part(Constraint constraint, boolean isTrue) {

        private boolean is(boolean value) {
            return constraint == null && isTrue == value;
        }
    }

    /** Replaces the features by <code>false</code>. */
    private static Part withoutModules(Constraint constraint, Set<String> modules) {
        if (literals(constraint).stream().noneMatch(modules::contains)) {
            return new Part(constraint, false);
        }
        List<Part> parts = constraint.getConstraintSubParts().stream()
                .map(p -> withoutModules(p, modules))
                .toList();
        return switch (constraint) {
            case LiteralConstraint literal -> new Part(null, false);
            case ParenthesisConstraint p -> parts.getFirst();
            case NotConstraint p -> not(parts.getFirst());
            case AndConstraint p -> join(parts, true);
            case OrConstraint p -> join(parts, false);
            case ImplicationConstraint p -> {
                if (parts.getFirst().constraint() != null && parts.getLast().constraint() != null) {
                    yield new Part(
                            new ImplicationConstraint(
                                    parts.getFirst().constraint(),
                                    parts.getLast().constraint()),
                            false);
                }
                yield join(List.of(not(parts.getFirst()), parts.getLast()), false);
            }
            case EquivalenceConstraint p -> {
                if (parts.getFirst().constraint() == null) {
                    yield parts.getFirst().isTrue() ? parts.getLast() : not(parts.getLast());
                }
                if (parts.getLast().constraint() == null) {
                    yield parts.getLast().isTrue() ? parts.getFirst() : not(parts.getFirst());
                }
                yield new Part(
                        new EquivalenceConstraint(
                                parts.getFirst().constraint(), parts.getLast().constraint()),
                        false);
            }
            default -> throw new IllegalStateException("The value m is not supported in " + constraint);
        };
    }

    private static Part not(Part part) {
        return part.constraint() == null
                ? new Part(null, !part.isTrue())
                : new Part(new NotConstraint(part.constraint()), false);
    }

    private static Part join(List<Part> parts, boolean isAnd) {
        if (parts.stream().anyMatch(p -> p.is(!isAnd))) {
            return new Part(null, !isAnd);
        }
        List<Constraint> others =
                parts.stream().map(Part::constraint).filter(Objects::nonNull).toList();
        Constraint[] operands = others.toArray(Constraint[]::new);
        Optional<Constraint> single = others.size() == 1 ? Optional.of(others.getFirst()) : Optional.empty();
        return others.isEmpty()
                ? new Part(null, isAnd)
                : new Part(
                        single.orElseGet(() -> isAnd ? new AndConstraint(operands) : new OrConstraint(operands)),
                        false);
    }
}
