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

import de.kit.kastel.travart.kconfig.transformation.KconfigChoiceGroups;
import de.vill.model.Feature;
import de.vill.model.FeatureModel;
import de.vill.model.Group;
import de.vill.model.Group.GroupType;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.logicng.backbones.Backbone;
import org.logicng.datastructures.Tristate;
import org.logicng.formulas.CType;
import org.logicng.formulas.Formula;
import org.logicng.formulas.FormulaFactory;
import org.logicng.formulas.Literal;
import org.logicng.formulas.Variable;
import org.logicng.solvers.MiniSat;
import org.logicng.solvers.SATSolver;
import org.logicng.solvers.SolverState;

/**
 * Finds the features that the user cannot really choose: they are selected in
 * every configuration, in none, or always together with their parent. All other
 * features are free.
 */
public final class FeatureDecisions {

    private static final Logger LOGGER = LogManager.getLogger();

    private final FormulaFactory f;
    private final String root;
    private final Map<String, Feature> features = new LinkedHashMap<>();
    /** Knows everything that the feature tree ensures in Kconfig without any constraint. */
    private final SATSolver tree;

    private final SolverState onlyTree;
    /** Knows the constraints too. It is only created if it is needed. */
    private SATSolver complete;

    private final Collection<Formula> constraints;
    private final Collection<Formula> rules;
    private final Set<String> alwaysSelected = new HashSet<>();
    private final Set<String> neverSelected = new HashSet<>();
    private final Set<String> selectedWithParent = new HashSet<>();

    /**
     * @param constraints the cross-tree constraints
     * @param rules       what is always true for the comparisons in the constraints
     */
    public FeatureDecisions(
            FeatureModel model, Collection<Formula> constraints, Collection<Formula> rules, FormulaFactory f) {
        this.f = f;
        this.constraints = constraints;
        this.rules = rules;
        this.tree = MiniSat.miniSat(f);
        String root = model.getRootFeature().getFeatureName();
        this.root = root;
        addFeatures(model.getRootFeature());
        addTree(tree);
        this.onlyTree = tree.saveState();
        addConstraints(tree);
        alwaysSelected.add(root);
        if (tree.sat() == Tristate.TRUE) {
            decide();
        } else {
            LOGGER.warn("The feature model has no valid configuration");
        }
        tree.loadState(onlyTree);
    }

    private void addFeatures(Feature feature) {
        features.put(feature.getFeatureName(), feature);
        feature.getChildren().forEach(g -> g.getFeatures().forEach(this::addFeatures));
    }

    private void addTree(SATSolver solver) {
        solver.add(f.variable(root));
        features.values().forEach(feature -> addGroups(feature, solver));
        solver.add(rules);
    }

    private void addConstraints(SATSolver solver) {
        features.values().forEach(parent -> parent.getChildren().forEach(g -> addBounds(parent, g, solver)));
        solver.add(constraints);
    }

    private void addGroups(Feature feature, SATSolver solver) {
        Variable parent = f.variable(feature.getFeatureName());
        for (Group group : feature.getChildren()) {
            List<Variable> members = variables(group);
            members.forEach(m -> solver.add(f.implication(m, parent)));
            switch (group.GROUPTYPE) {
                case MANDATORY -> members.forEach(m -> solver.add(f.implication(parent, m)));
                case ALTERNATIVE, GROUP_CARDINALITY -> {
                    // Only a choice ensures this, all other cardinalities are constraints
                    if (!KconfigChoiceGroups.isOtherCardinality(group)) {
                        solver.add(f.amo(members));
                    }
                }
                default -> {
                    // Members of an optional group only need their parent, an or group is a constraint
                }
            }
        }
    }

    private List<Variable> variables(Group group) {
        return group.getFeatures().stream()
                .map(m -> f.variable(m.getFeatureName()))
                .toList();
    }

    /** Adds how many features of the group are needed if its parent is selected, and how many are possible. */
    private void addBounds(Feature parent, Group group, SATSolver solver) {
        Literal noParent = f.literal(parent.getFeatureName(), false);
        List<Variable> members = variables(group);
        if (group.GROUPTYPE == GroupType.OR || KconfigChoiceGroups.isExactlyOne(group)) {
            solver.add(f.or(noParent, f.or(members)));
        } else if (KconfigChoiceGroups.isOtherCardinality(group)) {
            int lower = group.getCardinality().lower;
            List<Literal> literals = new ArrayList<>(members);
            List<Integer> weights = new ArrayList<>(Collections.nCopies(members.size(), 1));
            // Without the parent, the lower bound is always met
            literals.add(noParent);
            weights.add(lower);
            solver.add(f.pbc(CType.GE, lower, literals, weights));
            solver.add(f.cc(CType.LE, group.getCardinality().upper, members));
        }
    }

    /**
     * Whether the model already ensures that at least and at most so many of these
     * features are selected together with the feature above them.
     */
    public boolean isEnsured(Feature parent, Collection<Feature> members, int lower, int upper) {
        if (complete == null) {
            complete = MiniSat.miniSat(f);
            addTree(complete);
            addConstraints(complete);
        }
        List<Variable> variables =
                members.stream().map(m -> f.variable(m.getFeatureName())).toList();
        boolean isLowerEnsured = lower == 0 || !isPossible(parent, f.cc(CType.LE, lower - 1, variables));
        return isLowerEnsured && (upper >= members.size() || !isPossible(parent, f.cc(CType.GE, upper + 1, variables)));
    }

    private boolean isPossible(Feature parent, Formula formula) {
        SolverState state = complete.saveState();
        complete.add(f.variable(parent.getFeatureName()));
        complete.add(formula);
        boolean result = complete.sat() == Tristate.TRUE;
        complete.loadState(state);
        return result;
    }

    private void decide() {
        Backbone backbone =
                tree.backbone(features.keySet().stream().map(f::variable).toList());
        backbone.getPositiveBackbone().forEach(v -> alwaysSelected.add(v.name()));
        backbone.getNegativeBackbone().forEach(v -> neverSelected.add(v.name()));
        features.values().stream()
                .filter(x -> !isDecided(x.getFeatureName()))
                .filter(x -> tree.sat(List.of(
                                f.literal(x.getFeatureName(), false),
                                f.literal(x.getParentFeature().getFeatureName(), true)))
                        == Tristate.FALSE)
                .forEach(x -> selectedWithParent.add(x.getFeatureName()));
    }

    /** All features, every parent before its children. */
    Collection<Feature> features() {
        return features.values();
    }

    Feature feature(String name) {
        return features.get(name);
    }

    public boolean isAlwaysSelected(String name) {
        return alwaysSelected.contains(name);
    }

    public boolean isNeverSelected(String name) {
        return neverSelected.contains(name);
    }

    private boolean isDecided(String name) {
        return alwaysSelected.contains(name) || neverSelected.contains(name);
    }

    /** Whether a feature is always selected together with its parent, for example because it is mandatory. */
    public boolean isSelectedWithParent(Feature feature) {
        Group group = feature.getParentGroup();
        // The groups are needed for a model without a valid configuration, the solver finds nothing there
        return group != null
                && (group.GROUPTYPE == GroupType.MANDATORY
                        || selectedWithParent.contains(feature.getFeatureName())
                        || group.GROUPTYPE == GroupType.OR
                                && group.getFeatures().size() == 1);
    }

    /** Whether the feature can be selected or not, independent of its parent. */
    boolean isFree(Feature feature) {
        return !isDecided(feature.getFeatureName()) && !isSelectedWithParent(feature);
    }

    /** Returns the feature itself, or the first one above it that decides whether it is selected. */
    String decidingFeature(String name) {
        Feature feature = features.get(name);
        while (isSelectedWithParent(feature)) {
            feature = feature.getParentFeature();
        }
        return feature.getFeatureName();
    }

    /**
     * Replaces all features by free ones.
     *
     * @param clause literals, at least one of them must be true
     * @return the literals that are still open, or nothing if one of them is always
     *         true
     */
    Optional<Set<Literal>> simplify(Collection<Literal> clause) {
        Set<Literal> open = new LinkedHashSet<>();
        for (Literal literal : clause) {
            if (!features.containsKey(literal.name())) {
                // A comparison
                if (open.contains(literal.negate())) {
                    return Optional.empty();
                }
                open.add(literal);
                continue;
            }
            String name = alwaysSelected.contains(literal.name()) ? literal.name() : decidingFeature(literal.name());
            boolean isAlways = alwaysSelected.contains(name);
            if (isAlways || neverSelected.contains(name)) {
                if (isAlways == literal.phase()) {
                    return Optional.empty();
                }
                continue;
            }
            Literal decisive = f.literal(name, literal.phase());
            if (open.contains(decisive.negate())) {
                return Optional.empty();
            }
            open.add(decisive);
        }
        return Optional.of(open);
    }

    /** Uses these clauses in addition to the feature tree for the next checks. */
    void assume(Collection<Set<Literal>> clauses) {
        tree.loadState(onlyTree);
        clauses.forEach(this::assumeAlso);
    }

    void assumeAlso(Set<Literal> clause) {
        tree.add(f.or(clause));
    }

    /** Checks whether the feature tree and the assumed clauses already ensure this one. */
    boolean isImplied(Collection<Literal> clause) {
        return tree.sat(clause.stream().map(Literal::negate).toList()) == Tristate.FALSE;
    }
}
