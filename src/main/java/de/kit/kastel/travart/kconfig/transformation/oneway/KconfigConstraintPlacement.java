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

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.commons.lang3.tuple.MutablePair;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.logicng.backbones.Backbone;
import org.logicng.datastructures.Tristate;
import org.logicng.formulas.CType;
import org.logicng.formulas.FType;
import org.logicng.formulas.Formula;
import org.logicng.formulas.FormulaFactory;
import org.logicng.formulas.Literal;
import org.logicng.formulas.Variable;
import org.logicng.solvers.MiniSat;
import org.logicng.solvers.SATSolver;

import at.jku.cps.travart.core.helpers.TraVarTUtils;
import de.kit.kastel.travart.kconfig.model.KconfigGraph;
import de.kit.kastel.travart.kconfig.model.KconfigNode;
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigChoice;
import de.kit.kastel.travart.kconfig.parser.KconfigExpressions;
import de.vill.model.Feature;
import de.vill.model.FeatureModel;
import de.vill.model.Group;
import de.vill.model.Group.GroupType;
import de.vill.model.constraint.Constraint;

/**
 * Decides which symbol gets a constraint <code>a =&gt; Y</code>.
 * <p>
 * Kconfig cannot forbid a configuration, a symbol can only react to other
 * symbols. Usually <code>a</code> depends on <code>Y</code>. Two symbols must not
 * depend on each other, so sometimes the constraint has to be written at the
 * other feature: <code>a</code> then switches it on or off.
 */
final class KconfigConstraintPlacement {

	private static final Logger LOGGER = LogManager.getLogger();

	private final KconfigGraph graph;
	private final FormulaFactory f;
	private final Map<String, Feature> features = new LinkedHashMap<>();
	/** The constraints of the feature tree, without the cross-tree constraints. */
	private final SATSolver tree;
	private final Set<String> alwaysSelected = new HashSet<>();
	private final Set<String> neverSelected = new HashSet<>();
	/** Not mandatory, but always selected together with the parent because of the constraints. */
	private final Set<String> selectedWithParent = new HashSet<>();
	/** The symbols and choices that a symbol or choice reacts to. */
	private final Map<String, Set<String>> references = new HashMap<>();
	/** The conditions that come from constraints, for each symbol. */
	private final Map<String, List<Formula>> conditions = new HashMap<>();
	/** When a symbol is switched on, although the user did not choose it. */
	private final Map<String, List<Formula>> switchedOn = new LinkedHashMap<>();

	KconfigConstraintPlacement(FeatureModel model, KconfigGraph graph, FormulaFactory f) {
		this.graph = graph;
		this.f = f;
		this.tree = MiniSat.miniSat(f);
		tree.add(f.variable(model.getRootFeature().getFeatureName()));
		addToTree(model.getRootFeature());
		graph.dependencies().entries()
				.forEach(e -> addReferences(key(e.getKey()), keys(e.getValue().getLeft())));
		decideFeatures(model);
	}

	private void addToTree(Feature feature) {
		features.put(feature.getFeatureName(), feature);
		Variable parent = f.variable(feature.getFeatureName());
		for (Group group : feature.getChildren()) {
			List<Variable> members = group.getFeatures().stream().map(m -> f.variable(m.getFeatureName())).toList();
			members.forEach(m -> tree.add(f.implication(m, parent)));
			switch (group.GROUPTYPE) {
			case MANDATORY -> members.forEach(m -> tree.add(f.implication(parent, m)));
			case OR -> tree.add(f.implication(parent, f.or(members)));
			case ALTERNATIVE -> {
				tree.add(f.implication(parent, f.or(members)));
				tree.add(f.amo(members));
			}
			case GROUP_CARDINALITY -> tree.add(f.cc(CType.LE, group.getCardinality().upper, members));
			default -> {
				// Members of an optional group only need their parent
			}
			}
			group.getFeatures().forEach(this::addToTree);
		}
	}

	/** Finds the features that are selected in every configuration, in none, or always with their parent. */
	private void decideFeatures(FeatureModel model) {
		var state = tree.saveState();
		for (Constraint constraint : TraVarTUtils.getOwnConstraints(model)) {
			tree.add(TraVarTUtils.buildFormulaFromConstraint(constraint, f));
		}
		if (tree.sat() == Tristate.TRUE) {
			Backbone backbone = tree.backbone(features.keySet().stream().map(f::variable).toList());
			backbone.getPositiveBackbone().forEach(v -> alwaysSelected.add(v.name()));
			backbone.getNegativeBackbone().forEach(v -> neverSelected.add(v.name()));
			features.values().stream().filter(x -> !isDecided(x.getFeatureName()))
					.filter(x -> tree.sat(List.of(f.literal(x.getFeatureName(), false),
							f.literal(x.getParentFeature().getFeatureName(), true))) == Tristate.FALSE)
					.forEach(x -> selectedWithParent.add(x.getFeatureName()));
		} else {
			LOGGER.warn("The feature model has no valid configuration");
		}
		tree.loadState(state);
	}

	/**
	 * Adds the constraints to the symbols.
	 *
	 * @param constraints feature <code>a</code> and formula <code>Y</code> for each
	 *                    constraint <code>a =&gt; Y</code>
	 */
	void place(List<MutablePair<String, Formula>> constraints) {
		features.keySet().forEach(this::writeIfDecided);
		// First "depends on", so that all conditions are known when a feature has to be switched on.
		// Only constraints with a single feature on the right side can be written at the other feature.
		constraints.stream().sorted(Comparator.comparing(c -> c.getRight() instanceof Literal)).filter(c -> !placeAsDependsOn(c.getLeft(), c.getRight())).toList()
				.forEach(c -> placeAtOtherFeature(c.getLeft(), c.getRight()));
		// From the bottom to the top, because the condition of a group belongs to its parent
		List<Feature> parents = new ArrayList<>(features.values()).reversed();
		for (Feature parent : parents) {
			parent.getChildren().forEach(g -> avoidEmptyGroup(parent, g));
		}
		for (Feature parent : parents) {
			parent.getChildren().stream().filter(g -> g.GROUPTYPE == GroupType.OR).forEach(this::selectAtLeastOne);
		}
		switchedOn.forEach((name, when) -> switchOn(graph.nodes().get(name), f.or(when)));
	}

	private void writeIfDecided(String name) {
		KconfigNode symbol = graph.nodes().get(name);
		Feature parent = features.get(name).getParentFeature();
		if (alwaysSelected.contains(name) || selectedWithParent.contains(name)) {
			if (symbol.getEnclosingNode() instanceof KconfigChoice choice) {
				// All others are never selected, so the choice has only this symbol left
				choice.setOptional(false);
			} else {
				setAlwaysSelected(symbol);
			}
		} else if (neverSelected.contains(name) && !neverSelected.contains(parent.getFeatureName())) {
			graph.dependencies().put(symbol, MutablePair.of(f.falsum(), false));
		}
	}

	/** @return whether nothing else has to be done for this constraint */
	private boolean placeAsDependsOn(String source, Formula condition) {
		if (alwaysSelected.contains(source)) {
			if (condition.variables().stream().anyMatch(v -> !isDecided(v.name()))) {
				LOGGER.warn("Kconfig cannot express {}, because {} is always selected", condition, source);
			}
			return true;
		}
		return addDependsOn(decidingFeature(source), condition) || neverSelected.contains(source)
				|| isImpliedByTree(source, condition);
	}

	private void placeAtOtherFeature(String source, Formula condition) {
		String symbol = decidingFeature(source);
		switch (condition) {
		case Variable selected -> switchOnBy(symbol, decidingFeature(selected.name()));
		case Literal excluded -> {
			if (!addDependsOn(decidingFeature(excluded.name()), f.literal(symbol, false))) {
				LOGGER.warn("Kconfig cannot express {} => {}", source, condition);
			}
		}
		// The writer reports the loop
		default -> graph.dependencies().put(graph.nodes().get(symbol), MutablePair.of(condition, false));
		}
	}

	private void place(String source, Formula condition) {
		if (!placeAsDependsOn(source, condition)) {
			placeAtOtherFeature(source, condition);
		}
	}

	private boolean isDecided(String name) {
		return alwaysSelected.contains(name) || neverSelected.contains(name);
	}

	/** For example, two features of an alternative group always exclude each other. */
	private boolean isImpliedByTree(String source, Formula condition) {
		var state = tree.saveState();
		tree.add(f.and(f.variable(source), condition.negate()));
		boolean isImplied = tree.sat() == Tristate.FALSE;
		tree.loadState(state);
		return isImplied;
	}

	/**
	 * Some features are always selected together with their parent, for example
	 * mandatory features. So the constraint has to be written at the first parent
	 * for which this is not the case.
	 */
	private String decidingFeature(String name) {
		Feature feature = features.get(name);
		while (feature.getParentFeature() != null && isSelectedWithParent(feature)) {
			feature = feature.getParentFeature();
		}
		return feature.getFeatureName();
	}

	/** The groups are needed for a model without a valid configuration, the solver finds nothing there. */
	private boolean isSelectedWithParent(Feature feature) {
		Group group = feature.getParentGroup();
		return group.GROUPTYPE == GroupType.MANDATORY || selectedWithParent.contains(feature.getFeatureName())
				|| group.GROUPTYPE == GroupType.OR && group.getFeatures().size() == 1;
	}

	/** Adds a <code>depends on</code>, unless symbols would then depend on each other. */
	private boolean addDependsOn(String name, Formula condition) {
		KconfigNode symbol = graph.nodes().get(name);
		if (!canReferTo(key(symbol), keys(condition))) {
			return false;
		}
		addReferences(key(symbol), keys(condition));
		graph.dependencies().put(symbol, MutablePair.of(condition, false));
		conditions.computeIfAbsent(name, n -> new ArrayList<>()).add(condition);
		return true;
	}

	/** Makes sure that <code>name</code> and everything that it needs are selected if <code>by</code> is. */
	private void switchOnBy(String by, String name) {
		if (name.equals(by) || switchedOn.getOrDefault(name, List.of()).contains(f.variable(by))) {
			return;
		}
		KconfigNode symbol = graph.nodes().get(name);
		Feature parent = features.get(name).getParentFeature();
		if (!alwaysSelected.contains(parent.getFeatureName()) && !parent.getFeatureName().equals(by)) {
			place(by, f.variable(parent.getFeatureName()));
		}
		if (symbol.getEnclosingNode() instanceof KconfigChoice choice) {
			if (choice.isOptional() || !canReferTo(choice.getName(), Set.of(key(graph.nodes().get(by))))) {
				LOGGER.warn("Kconfig cannot express {} => {}", by, name);
				return;
			}
			choice.getContents().stream().filter(other -> !other.equals(symbol))
					.forEach(other -> addDependsOn(other.getName(), f.literal(by, false)));
		} else if (canReferTo(name, Set.of(key(graph.nodes().get(by))))) {
			addReferences(name, Set.of(key(graph.nodes().get(by))));
			switchedOn.computeIfAbsent(name, n -> new ArrayList<>()).add(f.variable(by));
			List.copyOf(conditions.getOrDefault(name, List.of())).forEach(c -> place(by, c));
		} else {
			LOGGER.warn("Kconfig cannot express {} => {}", by, name);
		}
	}

	private List<Feature> selectable(Group group) {
		return group.getFeatures().stream().filter(m -> !neverSelected.contains(m.getFeatureName())).toList();
	}

	/**
	 * A group is empty if the conditions of all its features are not met. Its
	 * parent then must not be selected.
	 */
	private void avoidEmptyGroup(Feature parent, Group group) {
		String symbol = decidingFeature(parent.getFeatureName());
		List<Feature> members = selectable(group);
		if (group.GROUPTYPE != GroupType.OR && group.GROUPTYPE != GroupType.ALTERNATIVE || neverSelected.contains(symbol)
				|| members.isEmpty() || members.stream().anyMatch(m -> !conditions.containsKey(m.getFeatureName()))) {
			return;
		}
		Formula condition = f.or(members.stream().map(m -> f.and(conditions.get(m.getFeatureName()))).toList());
		if (condition.type() != FType.TRUE
				&& (alwaysSelected.contains(symbol) || !addDependsOn(symbol, condition))) {
			LOGGER.warn("The group below {} can be empty in Kconfig", parent.getFeatureName());
		}
	}

	/**
	 * Makes sure that at least one feature of an or group is selected: one of them is
	 * switched on as long as all others are off. If possible, it has no condition,
	 * because then it can always be switched on.
	 */
	private void selectAtLeastOne(Group group) {
		List<String> members = selectable(group).stream().map(Feature::getFeatureName).toList();
		if (members.isEmpty()
				|| members.stream().anyMatch(m -> alwaysSelected.contains(m) || selectedWithParent.contains(m))) {
			return;
		}
		if (members.size() == 1) {
			setAlwaysSelected(graph.nodes().get(members.getFirst()));
			return;
		}
		List<String> possible = members.reversed().stream().filter(m -> canReferTo(m, without(members, m))).toList();
		if (possible.isEmpty()) {
			LOGGER.warn("The or group with {} can be empty in Kconfig", members);
			return;
		}
		String last = possible.stream().filter(m -> !conditions.containsKey(m)).findFirst().orElse(possible.getFirst());
		addReferences(last, without(members, last));
		switchedOn.computeIfAbsent(last, n -> new ArrayList<>())
				.add(f.and(without(members, last).stream().map(m -> f.literal(m, false)).toList()));
	}

	private static List<String> without(List<String> names, String name) {
		return names.stream().filter(n -> !n.equals(name)).toList();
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

	/** The user can only change the symbol if the condition is not met. Otherwise it is selected. */
	private static void switchOn(KconfigNode symbol, Formula when) {
		String canBeChanged = KconfigExpressions.write(when.negate().nnf());
		if (symbol.getPrompt() != null && symbol.getPromptCondition() == null) {
			symbol.setPromptCondition(canBeChanged);
			symbol.setDefaults(List.of("y"));
			return;
		}
		// The symbol already has its own rule for the case that the user cannot choose it
		if (symbol.getPromptCondition() != null) {
			symbol.setPromptCondition("(" + symbol.getPromptCondition() + ") && (" + canBeChanged + ")");
		}
		List<String> defaults = new ArrayList<>(List.of("y if " + KconfigExpressions.write(when.nnf())));
		defaults.addAll(symbol.getDefaults());
		symbol.setDefaults(defaults);
	}

	/** Whether a symbol of a choice is selected also depends on all others, so they count as one. */
	private static String key(KconfigNode node) {
		return node.getEnclosingNode() instanceof KconfigChoice choice ? choice.getName() : node.getName();
	}

	private Set<String> keys(Formula formula) {
		return formula.variables().stream().map(v -> graph.nodes().get(v.name()))
				.map(n -> n == null ? "" : key(n)).collect(Collectors.toSet());
	}

	private void addReferences(String from, Collection<String> to) {
		references.computeIfAbsent(from, n -> new HashSet<>()).addAll(to);
	}

	/** Checks that none of the targets already depends on the source. */
	private boolean canReferTo(String source, Collection<String> targets) {
		Deque<String> open = new ArrayDeque<>(targets);
		Set<String> visited = new HashSet<>();
		while (!open.isEmpty()) {
			String next = open.pop();
			if (next.equals(source)) {
				return false;
			}
			if (visited.add(next)) {
				open.addAll(references.getOrDefault(next, Set.of()));
			}
		}
		return true;
	}
}
