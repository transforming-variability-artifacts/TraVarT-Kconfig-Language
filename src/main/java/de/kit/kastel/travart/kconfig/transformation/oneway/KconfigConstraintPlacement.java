/*******************************************************************************
 * This Source Code Form is subject to the terms of the Mozilla
 * Public License, v. 2.0. If a copy of the MPL was not distributed
 * with this file, You can obtain one at
 * https://mozilla.org/MPL/2.0/.
 *
 * Contributors:
 * 	@author Kaan Berk Yaman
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
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigChoice;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigIntNode;
import de.kit.kastel.travart.kconfig.parser.KconfigExpressions;
import de.kit.kastel.travart.kconfig.transformation.KconfigChoiceGroups;
import de.kit.kastel.travart.kconfig.transformation.KconfigNames;
import de.kit.kastel.travart.kconfig.transformation.KconfigNumbersAndTexts;
import de.vill.model.Feature;
import de.vill.model.FeatureModel;
import de.vill.model.Group;
import de.vill.model.Group.GroupType;
import de.vill.model.constraint.Constraint;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.apache.commons.lang3.tuple.MutablePair;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.logicng.datastructures.Tristate;
import org.logicng.formulas.Equivalence;
import org.logicng.formulas.FType;
import org.logicng.formulas.Formula;
import org.logicng.formulas.FormulaFactory;
import org.logicng.formulas.Literal;
import org.logicng.formulas.Variable;
import org.logicng.solvers.MiniSat;
import org.logicng.solvers.SATSolver;
import org.logicng.solvers.SolverState;
import org.logicng.transformations.cnf.CNFFactorization;

/**
 * Writes the constraints to the symbols, so that Kconfig allows exactly the
 * configurations of the feature model.
 * <p>
 * Kconfig cannot forbid a configuration, a symbol can only react to other
 * symbols. Therefore:
 * <ol>
 * <li>All constraints are split into clauses such as <code>A | B | !C</code>.</li>
 * <li>The symbols get a fixed order. Every clause is written at its last symbol,
 * so a symbol only reacts to earlier ones and there are no loops. The symbol
 * depends on the other parts of the clause, or it is switched on if they are not
 * met.</li>
 * <li>The symbols are processed from the last to the first. If one clause can
 * switch a symbol on while another one forbids it, both are combined to a new
 * clause for the earlier symbols, which makes sure that this never happens.</li>
 * </ol>
 * This is known as variable elimination (Davis and Putnam).
 */
final class KconfigConstraintPlacement {

    private static final Logger LOGGER = LogManager.getLogger();

    /** A single constraint can have very many clauses. */
    private static final int MAX_CLAUSES = 4000;

    /** Combining clauses can create very many new ones. The largest test model needs about 3,200 combinations. */
    private static final int MAX_COMBINATIONS = 10_000;

    private static final Pattern NAME = Pattern.compile("[^\\s!&|()=<>]+");

    private final KconfigGraph graph;
    private final FormulaFactory f;
    /** Only needed for texts, the symbols are renamed later. */
    private final KconfigNames names;

    private final FeatureDecisions decisions;
    /** The clauses, each one at its last unit. */
    private final Map<Unit, Set<Set<Literal>>> clauses = new LinkedHashMap<>();

    private final Map<String, Unit> units = new LinkedHashMap<>();
    /** The values of numbers and texts. */
    private final FeatureValues values;

    private final Map<String, Unit> valueUnits = new LinkedHashMap<>();
    /** Clauses that only repeat a default value or a range. */
    private final Set<Set<Literal>> repeated = new HashSet<>();
    /** The constraints that Kconfig cannot express, or only a part of them. */
    private final Set<Constraint> incomplete = Collections.newSetFromMap(new IdentityHashMap<>());
    /** The comparisons in clauses that cannot limit the value. */
    private final Set<String> lostComparisons = new HashSet<>();

    private final Map<Constraint, Formula> formulas = new IdentityHashMap<>();
    private final List<Constraint> written = new ArrayList<>();
    private int combinations = 0;
    /** Whether the solver knows all clauses that are not written yet. */
    private boolean isPrepared = false;

    /**
     * One symbol, or all symbols of a choice: only one of them can be selected, so
     * they are decided together. The value of a number or text is a unit too.
     */
    private static final class Unit {
        private final List<String> symbols = new ArrayList<>();
        private final Set<Unit> earlier = new LinkedHashSet<>();
        private final boolean isChoice;
        private int position;

        private Unit(boolean isChoice) {
            this.isChoice = isChoice;
        }
    }

    /** @param ignored constraints that do not have to be written */
    KconfigConstraintPlacement(
            FeatureModel model,
            KconfigGraph graph,
            Set<Constraint> ignored,
            FeatureValues values,
            KconfigNames names,
            FormulaFactory f) {
        this.graph = graph;
        this.values = values;
        this.names = names;
        this.f = f;
        // Also the constraints that are attributes of a feature
        for (Constraint constraint : model.getConstraints()) {
            if (!ignored.contains(constraint)) {
                written.add(constraint);
                values.toFormula(constraint)
                        .filter(this::hasOnlySymbols)
                        .ifPresentOrElse(x -> formulas.put(constraint, x), () -> incomplete.add(constraint));
            }
        }
        List<Formula> constraints =
                written.stream().map(formulas::get).filter(Objects::nonNull).toList();
        Set<Formula> ofValues = findOwnConstraints(constraints);
        this.decisions = new FeatureDecisions(model, constraints, values.rules(), f);
        decisions.features().stream()
                .filter(x -> graph.nodes().containsKey(x.getFeatureName()))
                .forEach(this::writeIfDecided);

        List<Set<Literal>> open = new ArrayList<>(
                constraints.stream().flatMap(c -> split(c).stream()).toList());
        constraints.stream()
                .filter(c -> c.variables().stream()
                        .anyMatch(v -> values.comparison(v.name()).isPresent()))
                .filter(c -> isImplied(List.of(c), ofValues))
                .forEach(c -> repeated.addAll(split(c)));
        createUnits();
        createValueUnits();
        placeAfterOwnConditions();
        constraints.forEach(this::placeAfterOtherSide);
        orderUnits(open);
        open.forEach(this::add);
    }

    /**
     * Returns the constraints that the default values and ranges of numbers and texts
     * already ensure. A range without its constraints has no meaning in UVL, so it is
     * left out.
     */
    private Set<Formula> findOwnConstraints(List<Formula> constraints) {
        KconfigGraph withValues = FeatureValues.addTo(graph, values.symbols());
        Set<Formula> result = new HashSet<>();
        for (KconfigNode symbol : values.symbols().values()) {
            Set<Formula> own = createConstraints(symbol, withValues);
            if (symbol instanceof KconfigIntNode number && !isImplied(own, constraints)) {
                number.setRanges(List.of());
                own = createConstraints(symbol, withValues);
            }
            result.addAll(own);
        }
        return result;
    }

    /** Two constraints can mean the same but look different, so they are compared with a solver. */
    private boolean isImplied(Collection<Formula> formulas, Collection<Formula> by) {
        SATSolver solver = MiniSat.miniSat(f);
        solver.add(values.rules());
        solver.add(by);
        SolverState state = solver.saveState();
        return formulas.stream().allMatch(formula -> {
            solver.add(formula.negate());
            boolean isImplied = solver.sat() == Tristate.FALSE;
            solver.loadState(state);
            return isImplied;
        });
    }

    private Set<Formula> createConstraints(KconfigNode symbol, KconfigGraph withValues) {
        FeatureModel result = new FeatureModel();
        KconfigNumbersAndTexts.addConstraints(result, symbol, withValues, f);
        return TraVarTUtils.getOwnConstraints(result).stream()
                .map(values::toFormula)
                .flatMap(Optional::stream)
                .collect(Collectors.toSet());
    }

    /**
     * Returns the constraints that {@link #write()} could not write completely, in
     * the order of the model.
     */
    List<Constraint> notExpressed() {
        formulas.forEach((constraint, formula) -> {
            if (numberOfClauses(formula.nnf()) > MAX_CLAUSES
                    || formula.variables().stream().anyMatch(v -> lostComparisons.contains(v.name()))) {
                incomplete.add(constraint);
            }
        });
        return written.stream().filter(incomplete::contains).toList();
    }

    private boolean hasOnlySymbols(Formula constraint) {
        boolean isSupported = constraint.variables().stream()
                .allMatch(v -> graph.nodes().containsKey(v.name())
                        || values.comparison(v.name()).isPresent());
        if (!isSupported) {
            LOGGER.warn("Kconfig cannot express {}, not all parts are symbols", constraint);
        }
        return isSupported;
    }

    private void writeIfDecided(Feature feature) {
        KconfigNode symbol = graph.nodes().get(feature.getFeatureName());
        Feature parent = feature.getParentFeature();
        if (decisions.isAlwaysSelected(feature.getFeatureName()) || decisions.isSelectedWithParent(feature)) {
            if (symbol.getEnclosingNode() instanceof KconfigChoice choice) {
                // All others are never selected, so the choice has only this symbol left
                choice.setOptional(false);
            } else {
                setAlwaysSelected(symbol);
            }
        } else if (decisions.isNeverSelected(feature.getFeatureName())
                && !decisions.isNeverSelected(parent.getFeatureName())) {
            graph.dependencies().put(symbol, MutablePair.of(f.falsum(), false));
        }
    }

    /** Splits a formula into clauses: at least one literal of each of them must be true. */
    private List<Set<Literal>> split(Formula formula) {
        Formula nnf = formula.nnf();
        if (numberOfClauses(nnf) > MAX_CLAUSES) {
            LOGGER.warn("Kconfig cannot express {}, it has too many parts", formula);
            return List.of();
        }
        Formula cnf = nnf.transform(new CNFFactorization());
        Stream<Formula> parts = cnf.type() == FType.AND ? cnf.stream() : Stream.of(cnf);
        return parts.filter(p -> !p.isConstantFormula())
                .map(p -> decisions.simplify(p.literals()))
                .flatMap(Optional::stream)
                .map(values::simplify)
                .flatMap(Optional::stream)
                .filter(c -> !c.isEmpty())
                .toList();
    }

    private static long numberOfClauses(Formula nnf) {
        return switch (nnf.type()) {
            case AND ->
                nnf.stream()
                        .mapToLong(KconfigConstraintPlacement::numberOfClauses)
                        .sum();
            case OR ->
                nnf.stream()
                        .mapToLong(KconfigConstraintPlacement::numberOfClauses)
                        .reduce(1, (a, b) -> Math.min(a * b, Integer.MAX_VALUE));
            default -> 1;
        };
    }

    private void createUnits() {
        Map<KconfigNode, Unit> choices = new HashMap<>();
        for (Feature feature : decisions.features()) {
            String name = feature.getFeatureName();
            if (!decisions.isFree(feature) || !graph.nodes().containsKey(name)) {
                continue;
            }
            KconfigNode choice = graph.nodes().get(name).getEnclosingNode();
            Unit unit = choice == null ? new Unit(false) : choices.computeIfAbsent(choice, c -> new Unit(true));
            unit.symbols.add(name);
            units.put(name, unit);
            Unit parent = parentOf(name);
            if (parent != null) {
                unit.earlier.add(parent);
            }
        }
    }

    /** A value comes after the symbol that switches it on, and after everything in its conditions. */
    private void createValueUnits() {
        values.symbols().keySet().forEach(name -> {
            Unit unit = new Unit(false);
            unit.symbols.add(name);
            valueUnits.put(name, unit);
            Unit selection = units.get(decisions.decidingFeature(name));
            if (selection != null) {
                unit.earlier.add(selection);
            }
        });
        valueUnits.forEach((name, unit) -> {
            KconfigNode symbol = values.symbols().get(name);
            placeAfterTexts(
                    unit, Stream.concat(Stream.ofNullable(symbol.getPromptCondition()), symbol.getDefaults().stream()));
            if (symbol instanceof KconfigIntNode number) {
                placeAfterTexts(unit, number.getRanges().stream());
            }
        });
    }

    /** Conditions and default values that are already there and decide whether a symbol is selected. */
    private void placeAfterOwnConditions() {
        units.forEach((name, unit) -> {
            KconfigNode symbol = graph.nodes().get(name);
            placeAfterTexts(unit, Stream.ofNullable(symbol.getPromptCondition()));
            if (!canAlwaysBeChosen(symbol)) {
                placeAfterTexts(unit, symbol.getDefaults().stream());
            }
        });
    }

    private static boolean canAlwaysBeChosen(KconfigNode symbol) {
        return symbol.getPrompt() != null && symbol.getPromptCondition() == null;
    }

    private void placeAfterTexts(Unit unit, Stream<String> texts) {
        texts.forEach(t -> placeAfterText(unit, t));
    }

    /** @return whether this is possible without a loop */
    private boolean placeAfterText(Unit unit, String text) {
        return placeAfter(
                unit,
                NAME.matcher(text)
                        .results()
                        .map(r -> unitOfSymbol(r.group()))
                        .filter(other -> other != null && other != unit)
                        .collect(Collectors.toSet()));
    }

    private Unit unitOfSymbol(String name) {
        if (valueUnits.containsKey(name)) {
            return valueUnits.get(name);
        }
        return decisions.feature(name) == null ? null : units.get(decisions.decidingFeature(name));
    }

    /**
     * If the user can always choose, a default value is only a suggestion. Kconfig
     * still does not allow a loop with the symbols in it.
     */
    private void placeAfterSuggestions() {
        units.forEach((name, unit) -> {
            KconfigNode symbol = graph.nodes().get(name);
            if (canAlwaysBeChosen(symbol)) {
                symbol.setDefaults(placeAfterDefaults(unit, symbol));
            }
            if (symbol.getEnclosingNode() != null) {
                symbol.getEnclosingNode().setDefaults(placeAfterDefaults(unit, symbol.getEnclosingNode()));
            }
        });
    }

    private List<String> placeAfterDefaults(Unit unit, KconfigNode symbol) {
        return symbol.getDefaults().stream()
                .filter(text -> {
                    boolean isPossible = placeAfterText(unit, text);
                    if (!isPossible) {
                        LOGGER.warn(
                                "The default value {} of {} is left out, because it creates a dependency loop",
                                text,
                                symbol.getName());
                    }
                    return isPossible;
                })
                .toList();
    }

    /** Returns the unit that decides a feature or comparison, or null. */
    private Unit unitOf(String name) {
        return values.comparison(name)
                .map(c -> c.features().stream()
                        .map(valueUnits::get)
                        .filter(Objects::nonNull)
                        .reduce((a, b) -> isAfter(b, a) ? b : a)
                        .orElse(null))
                .orElseGet(() -> units.get(name));
    }

    /** Two values that are compared get a fixed order too. */
    private boolean isAfter(Unit first, Unit second) {
        if (clauses.containsKey(first) || clauses.containsKey(second)) {
            return first.position > second.position;
        }
        return placeAfter(first, Set.of(second));
    }

    private Unit parentOf(String name) {
        return units.get(decisions.decidingFeature(
                decisions.feature(name).getParentFeature().getFeatureName()));
    }

    /** <code>A &lt;=&gt; Y</code>: A should follow Y, then it needs only a default value. */
    private void placeAfterOtherSide(Formula constraint) {
        if (constraint instanceof Equivalence e) {
            Stream.of(List.of(e.left(), e.right()), List.of(e.right(), e.left()))
                    .filter(sides -> sides.getFirst() instanceof Variable a
                            && units.containsKey(a.name())
                            && !units.get(a.name()).isChoice)
                    .filter(sides ->
                            placeAfter(units.get(((Variable) sides.getFirst()).name()), unitsOf(sides.getLast())))
                    .findFirst();
        }
    }

    private Set<Unit> unitsOf(Formula formula) {
        return formula.variables().stream()
                .map(v -> values.comparison(v.name()).isPresent()
                        ? unitOf(v.name())
                        : units.get(decisions.decidingFeature(v.name())))
                .filter(Objects::nonNull)
                .collect(Collectors.toCollection(LinkedHashSet::new));
    }

    /**
     * Every order gives the correct configurations. This one uses
     * <code>depends on</code> where possible, because it is easier to read.
     */
    private void orderUnits(List<Set<Literal>> open) {
        placeAfterSuggestions();
        open.forEach(this::chooseLast);
        List<Set<Literal>> groups = new ArrayList<>();
        List<Set<Literal>> tooMany = new ArrayList<>();
        for (Feature parent : decisions.features()) {
            for (Group group : parent.getChildren()) {
                lowerBound(parent, group).stream()
                        .map(decisions::simplify)
                        .flatMap(Optional::stream)
                        .filter(c -> !c.isEmpty())
                        .forEach(groups::add);
                upperBound(parent, group).stream()
                        .map(decisions::simplify)
                        .flatMap(Optional::stream)
                        .filter(c -> !c.isEmpty())
                        .forEach(tooMany::add);
            }
        }
        // The member that is switched on should not have a condition of its own, if possible
        Set<Unit> withCondition = open.stream()
                .flatMap(c -> c.stream().filter(l -> isLast(l, c)))
                .map(l -> unitOf(l.name()))
                .collect(Collectors.toSet());
        for (Set<Literal> group : groups) {
            List<Literal> members =
                    new ArrayList<>(group.stream().filter(Literal::phase).toList());
            Collections.reverse(members);
            members.stream()
                    .sorted(Comparator.comparing(m -> withCondition.contains(units.get(m.name()))))
                    .filter(m -> placeAfter(units.get(m.name()), others(m, group)))
                    .findFirst();
        }
        open.addAll(groups);
        tooMany.forEach(this::chooseLast);
        open.addAll(tooMany);

        List<Unit> order = new ArrayList<>();
        Stream.concat(units.values().stream(), valueUnits.values().stream())
                .forEach(u -> visit(u, order, new HashSet<>(order)));
        int position = 0;
        for (Unit unit : order) {
            unit.position = position;
            // Leaves space for the symbols of a choice, see writeWithoutChoice
            position += unit.symbols.size();
            clauses.put(unit, new LinkedHashSet<>());
        }
    }

    /** At least two of A, B and C are selected if this is the case for one of A and B, one of A and C, and one of B and C. */
    private List<List<Literal>> lowerBound(Feature parent, Group group) {
        int size = group.getFeatures().size();
        int lower = group.GROUPTYPE == GroupType.OR
                ? 1
                : KconfigChoiceGroups.isOtherCardinality(group) ? group.getCardinality().lower : 0;
        Literal noParent = f.literal(parent.getFeatureName(), false);
        if (lower > size) {
            return List.of(List.of(noParent));
        }
        List<List<Literal>> result = lower == 0 ? List.of() : combine(parent, group, size - lower + 1, true);
        result.forEach(c -> c.addFirst(noParent));
        return result;
    }

    /** At most one of A, B and C is selected if one of A and B is not selected, and so on. */
    private List<List<Literal>> upperBound(Feature parent, Group group) {
        return KconfigChoiceGroups.isOtherCardinality(group)
                        && group.getCardinality().upper < group.getFeatures().size()
                ? combine(parent, group, group.getCardinality().upper + 1, false)
                : List.of();
    }

    /** Returns all combinations of this many features. */
    private List<List<Literal>> combine(Feature parent, Group group, int size, boolean phase) {
        List<Literal> members = new ArrayList<>(group.getFeatures().stream()
                .map(m -> f.literal(m.getFeatureName(), phase))
                .toList());
        if (!phase) {
            // The last feature gets the condition, and it is chosen from the first literals
            Collections.reverse(members);
        }
        List<List<Literal>> result = new ArrayList<>();
        if (!combine(members, 0, size, new ArrayDeque<>(), result)) {
            LOGGER.warn(
                    "The cardinality {} of a group below {} needs too many conditions, some wrong configurations are possible",
                    group.getCardinality(),
                    parent.getFeatureName());
            return List.of();
        }
        return result;
    }

    /** @return whether there are not too many combinations */
    private static boolean combine(
            List<Literal> members, int start, int missing, Deque<Literal> chosen, List<List<Literal>> result) {
        if (missing == 0) {
            result.add(new ArrayList<>(chosen));
            return result.size() <= MAX_CLAUSES;
        }
        for (int i = start; i <= members.size() - missing; i++) {
            chosen.addLast(members.get(i));
            if (!combine(members, i + 1, missing - 1, chosen, result)) {
                return false;
            }
            chosen.removeLast();
        }
        return true;
    }

    private static void visit(Unit unit, List<Unit> order, Set<Unit> visited) {
        if (visited.add(unit)) {
            unit.earlier.forEach(e -> visit(e, order, visited));
            order.add(unit);
        }
    }

    private Set<Unit> others(Literal literal, Set<Literal> clause) {
        Set<Unit> others =
                clause.stream().map(l -> unitOf(l.name())).collect(Collectors.toCollection(LinkedHashSet::new));
        others.remove(unitOf(literal.name()));
        return others;
    }

    private boolean isLast(Literal literal, Set<Literal> clause) {
        return unitOf(literal.name()).earlier.containsAll(others(literal, clause));
    }

    /** <code>A =&gt; B</code> becomes <code>depends on B</code> if possible, and <code>A | B</code> switches B on. */
    private void chooseLast(Set<Literal> clause) {
        Map<Boolean, List<Literal>> literals = clause.stream()
                .collect(Collectors.partitioningBy(
                        l -> values.comparison(l.name()).isPresent()));
        List<Literal> candidates = new ArrayList<>(
                literals.get(false).stream().filter(Literal::phase).toList());
        Collections.reverse(candidates);
        candidates.addAll(
                0, literals.get(false).stream().filter(l -> !l.phase()).toList());
        // Kconfig has only a few ways to limit a value
        candidates.addAll(literals.get(true));
        candidates.stream()
                .filter(l -> placeAfter(unitOf(l.name()), others(l, clause)))
                .findFirst();
    }

    /** @return whether this is possible without a loop */
    private static boolean placeAfter(Unit unit, Set<Unit> others) {
        Deque<Unit> open = new ArrayDeque<>(others);
        Set<Unit> visited = new HashSet<>();
        while (!open.isEmpty()) {
            Unit next = open.pop();
            if (next == unit) {
                return false;
            }
            if (visited.add(next)) {
                open.addAll(next.earlier);
            }
        }
        unit.earlier.addAll(others);
        return true;
    }

    private void add(Set<Literal> clause) {
        if (!clause.isEmpty() && !isContained(clause) && !decisions.isImplied(clause)) {
            put(clause);
        }
    }

    private void put(Set<Literal> clause) {
        clauses.values().forEach(cs -> cs.removeIf(c -> c.containsAll(clause)));
        clauses.get(last(clause)).add(clause);
    }

    private Unit last(Set<Literal> clause) {
        return clause.stream()
                .map(l -> unitOf(l.name()))
                .max(Comparator.comparingInt(u -> u.position))
                .orElseThrow();
    }

    private boolean isContained(Set<Literal> clause) {
        return clauses.values().stream().flatMap(Set::stream).anyMatch(clause::containsAll);
    }

    /** Adds a combination of other clauses for the earlier symbols, if it is not already ensured. */
    private void passOn(Collection<Literal> literals) {
        Set<Literal> clause = new LinkedHashSet<>(literals);
        if (combinations >= MAX_COMBINATIONS
                || clause.isEmpty()
                || clause.stream().anyMatch(l -> clause.contains(l.negate()))
                || isContained(clause)) {
            return;
        }
        combinations++;
        if (combinations == MAX_COMBINATIONS) {
            LOGGER.warn("The constraints are too complex for Kconfig, some wrong configurations are possible");
            return;
        }
        if (!isPrepared) {
            decisions.assume(clauses.values().stream().flatMap(Set::stream).toList());
            isPrepared = true;
        }
        if (!decisions.isImplied(clause)) {
            put(clause);
            decisions.assumeAlso(clause);
        }
    }

    /** Writes all constraints to the symbols. */
    void write() {
        List<Unit> order = new ArrayList<>(clauses.keySet());
        Collections.reverse(order);
        order.forEach(this::write);
    }

    private void write(Unit unit) {
        // Only the clauses of the earlier symbols are left, so the combinations are checked against them
        Set<Set<Literal>> own = clauses.remove(unit);
        isPrepared = false;
        if (valueUnits.containsValue(unit)) {
            writeValue(unit.symbols.getFirst(), unit, own);
        } else if (!unit.isChoice) {
            writeSymbol(unit.symbols.getFirst(), own);
        } else if (isOptional(unit) && own.stream().anyMatch(c -> needsSymbol(c, unit))) {
            writeWithoutChoice(unit, own);
        } else {
            writeChoice(unit, own);
        }
    }

    private void writeValue(String name, Unit unit, Set<Set<Literal>> own) {
        if (repeated.containsAll(own) || decisions.isNeverSelected(name)) {
            return;
        }
        Set<String> above = new HashSet<>();
        for (Feature feature = decisions.feature(name); feature != null; feature = feature.getParentFeature()) {
            above.add(feature.getFeatureName());
        }
        ValueConditions conditions = new ValueConditions(name, values, f);
        for (Set<Literal> clause : own) {
            if (clause.stream().anyMatch(l -> l.phase() && above.contains(l.name()))) {
                continue; // The value is only there if this feature is selected
            }
            Map<Boolean, List<Literal>> literals = clause.stream()
                    .filter(l -> !above.contains(l.name()))
                    .collect(Collectors.partitioningBy(
                            l -> values.comparison(l.name()).isPresent() && unitOf(l.name()) == unit));
            if (!conditions.add(literals.get(true), literals.get(false))) {
                LOGGER.warn("Kconfig cannot limit the value of {} to {}, some wrong values are possible", name, clause);
                literals.get(true).forEach(l -> lostComparisons.add(l.name()));
            }
        }
        conditions.write(values.symbols().get(name), names, this::toText);
        List<Literal> notSelected = decisions
                .simplify(List.of(f.literal(name, false)))
                .map(List::copyOf)
                .orElse(List.of());
        conditions.conflicts().forEach(c -> passOn(join(c, notSelected)));
    }

    private String toText(Formula formula) {
        return KconfigExpressions.write(names.rename(values.toKconfig(formula.nnf())));
    }

    private boolean isOptional(Unit choice) {
        return graph.nodes().get(choice.symbols.getFirst()).getEnclosingNode() instanceof KconfigChoice node
                && node.isOptional();
    }

    /** Whether the clause cannot be met by an empty choice, unless its other parts are met. */
    private static boolean needsSymbol(Set<Literal> clause, Unit choice) {
        return clause.stream().noneMatch(l -> !l.phase() && choice.symbols.contains(l.name()));
    }

    /**
     * The user can always leave an optional choice empty, so none of its symbols can
     * be switched on. Therefore, the group is written without a choice: its symbols
     * exclude each other.
     */
    private void writeWithoutChoice(Unit choice, Set<Set<Literal>> own) {
        KconfigNode node = graph.nodes().get(choice.symbols.getFirst()).getEnclosingNode();
        List<MutablePair<Formula, Boolean>> conditions = graph.dependencies().remove(node);
        graph.nodes().remove(node.getName());
        ((KconfigChoice) node).getContents().forEach(member -> {
            member.setEnclosingNode(null);
            conditions.forEach(c -> graph.dependencies().put(member, MutablePair.of(c.getLeft(), c.getRight())));
        });
        List<Unit> symbols = new ArrayList<>();
        for (String name : choice.symbols) {
            Unit symbol = new Unit(false);
            symbol.symbols.add(name);
            symbol.position = choice.position + symbols.size();
            units.put(name, symbol);
            clauses.put(symbol, new LinkedHashSet<>());
            symbols.forEach(other -> put(
                    new LinkedHashSet<>(List.of(f.literal(other.symbols.getFirst(), false), f.literal(name, false)))));
            symbols.add(symbol);
        }
        own.forEach(this::put);
        symbols.reversed().forEach(this::write);
    }

    private void writeSymbol(String name, Set<Set<Literal>> own) {
        Literal selected = f.literal(name, true);
        List<List<Literal>> conditions = new ArrayList<>();
        List<List<Literal>> switchedOnUnless = new ArrayList<>();
        for (Set<Literal> clause : own) {
            (clause.contains(selected) ? switchedOnUnless : conditions).add(withoutSymbols(clause, List.of(name)));
        }
        Formula switchedOn =
                f.or(switchedOnUnless.stream().map(c -> f.or(c).negate()).toList());
        var parent = parentCondition(name);
        if (!conditions.isEmpty()
                && !switchedOnUnless.isEmpty()
                && combinations < MAX_COMBINATIONS
                && isDecidedByOthers(own, name, parent.orElse(List.of()))) {
            follow(graph.nodes().get(name), switchedOn);
        } else {
            addDependsOn(name, conditions);
            if (!switchedOnUnless.isEmpty()) {
                switchOn(graph.nodes().get(name), switchedOn);
            }
        }
        parent.ifPresent(conditions::add);
        for (List<Literal> unless : switchedOnUnless) {
            for (List<Literal> condition : conditions) {
                if (combinations < MAX_COMBINATIONS) {
                    passOn(join(unless, condition));
                }
            }
        }
    }

    /** Whether the user can never choose: the symbol is either switched on, or its conditions are not met. */
    private boolean isDecidedByOthers(Set<Set<Literal>> own, String name, List<Literal> parent) {
        decisions.assume(clauses.values().stream().flatMap(Set::stream).toList());
        own.forEach(c -> decisions.assumeAlso(new LinkedHashSet<>(withoutSymbols(c, List.of(name)))));
        return decisions.isImplied(parent.stream().map(Literal::negate).toList());
    }

    private void writeChoice(Unit choice, Set<Set<Literal>> own) {
        String first = choice.symbols.getFirst();
        var parent = parentCondition(first);
        Map<String, List<List<Literal>>> conditions = new LinkedHashMap<>();
        choice.symbols.forEach(s -> conditions.put(s, new ArrayList<>()));
        for (Set<Literal> clause : own) {
            List<Literal> rest = withoutSymbols(clause, choice.symbols);
            choice.symbols.stream()
                    .filter(s -> !allows(clause, s, choice.symbols))
                    .forEach(s -> conditions.get(s).add(rest));
            if (needsSymbol(clause, choice)) {
                // One of the symbols is needed, so the parent is too
                parent.ifPresent(p -> passOn(join(rest, p)));
            }
        }
        conditions.forEach(this::addDependsOn);
        if (!isOptional(choice) && conditions.values().stream().noneMatch(List::isEmpty)) {
            passOnThatOneIsPossible(
                    parent.map(p -> p.getFirst().negate()).map(List::of).orElse(List.of()), conditions.values());
        }
    }

    /** Whether the clause is met if this symbol of the choice is selected and all others are not. */
    private static boolean allows(Set<Literal> clause, String name, List<String> choice) {
        return clause.stream()
                .filter(l -> choice.contains(l.name()))
                .anyMatch(l -> l.phase() == l.name().equals(name));
    }

    /** If the parent is selected, the conditions of at least one symbol must be met. */
    private void passOnThatOneIsPossible(List<Literal> notParent, Collection<List<List<Literal>>> conditions) {
        Set<Set<Literal>> result = new LinkedHashSet<>(Set.of(new LinkedHashSet<>(notParent)));
        for (List<List<Literal>> ofSymbol : conditions) {
            Set<Set<Literal>> next = new LinkedHashSet<>();
            result.forEach(r -> ofSymbol.stream()
                    .map(c -> new LinkedHashSet<>(join(r, c)))
                    .filter(c -> c.stream().noneMatch(l -> c.contains(l.negate())))
                    .forEach(next::add));
            result = next.stream()
                    .filter(c -> next.stream().noneMatch(o -> o.size() < c.size() && c.containsAll(o)))
                    .collect(Collectors.toCollection(LinkedHashSet::new));
            if (result.size() > MAX_CLAUSES) {
                LOGGER.warn("The constraints are too complex for Kconfig, a choice can be empty");
                return;
            }
        }
        result.forEach(this::passOn);
    }

    /** The parent as a clause with one literal, or nothing if it is always selected. */
    private Optional<List<Literal>> parentCondition(String name) {
        return decisions
                .simplify(List.of(
                        f.literal(decisions.feature(name).getParentFeature().getFeatureName(), true)))
                .map(List::copyOf);
    }

    private static List<Literal> withoutSymbols(Set<Literal> clause, List<String> names) {
        return clause.stream().filter(l -> !names.contains(l.name())).toList();
    }

    private static List<Literal> join(Collection<Literal> left, Collection<Literal> right) {
        return Stream.concat(left.stream(), right.stream()).toList();
    }

    private void addDependsOn(String name, List<List<Literal>> conditions) {
        values.toKconfig(conditions)
                .forEach(c -> graph.dependencies().put(graph.nodes().get(name), MutablePair.of(c, false)));
    }

    /**
     * The user cannot change the symbol, it is selected whenever its
     * <code>depends on</code> lines are met. A <code>select</code> in the parent
     * would not be enough: Kconfig ignores it if the <code>depends on</code> lines
     * of the parent are not met.
     */
    static void setAlwaysSelected(KconfigNode node) {
        node.setPrompt(null);
        node.setPromptCondition(null);
        node.setDefaults(List.of("y"));
    }

    /** The symbol is selected exactly if the condition is met, the user cannot change it. */
    private void follow(KconfigNode symbol, Formula when) {
        symbol.setPrompt(null);
        symbol.setPromptCondition(null);
        symbol.setDefaults(List.of("y if " + toText(when)));
    }

    /** The user can only change the symbol if the condition is not met. Otherwise it is selected. */
    private void switchOn(KconfigNode symbol, Formula when) {
        String canBeChanged = toText(when.negate());
        if (symbol.getPrompt() != null && symbol.getPromptCondition() == null) {
            symbol.setPromptCondition(canBeChanged);
            symbol.setDefaults(List.of("y"));
            return;
        }
        // The symbol already has its own rule for the case that the user cannot choose it
        if (symbol.getPromptCondition() != null) {
            symbol.setPromptCondition("(" + symbol.getPromptCondition() + ") && (" + canBeChanged + ")");
        }
        List<String> defaults = new ArrayList<>(List.of("y if " + toText(when)));
        defaults.addAll(symbol.getDefaults());
        symbol.setDefaults(defaults);
    }
}
