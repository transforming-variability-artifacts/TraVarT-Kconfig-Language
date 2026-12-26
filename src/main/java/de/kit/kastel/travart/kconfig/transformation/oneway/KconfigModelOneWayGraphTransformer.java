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

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.commons.lang3.tuple.MutablePair;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.logicng.formulas.FType;
import org.logicng.formulas.Formula;
import org.logicng.formulas.FormulaFactory;
import org.logicng.formulas.Implication;
import org.logicng.formulas.Literal;
import org.logicng.formulas.Or;
import org.logicng.formulas.Variable;
import org.slf4j.event.Level;

import com.google.common.eventbus.EventBus;

import at.jku.cps.travart.core.FeatureModelStatistics;
import at.jku.cps.travart.core.benchmarking.IBenchmarkingEvent;
import at.jku.cps.travart.core.benchmarking.NewFeatureEvent;
import at.jku.cps.travart.core.benchmarking.OneToNTransformationEvent;
import at.jku.cps.travart.core.benchmarking.AdditionalConstraintEvent;
import at.jku.cps.travart.core.helpers.TraVarTUtils;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import de.kit.kastel.travart.kconfig.model.KconfigGraph;
import de.kit.kastel.travart.kconfig.model.KconfigModelImpl;
import de.kit.kastel.travart.kconfig.model.KconfigNode;
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigBooleanChoice;
import de.kit.kastel.travart.kconfig.model.nodes.menu.KconfigMenuNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigBooleanNode;
import de.kit.kastel.travart.kconfig.parser.KconfigExpressions;
import de.kit.kastel.travart.kconfig.parser.TreeProcessor;
import de.kit.kastel.travart.kconfig.transformation.KconfigChoiceGroups;
import de.kit.kastel.travart.kconfig.transformation.KconfigDefaults;
import de.kit.kastel.travart.kconfig.transformation.KconfigPromptConditions;
import de.kit.kastel.travart.kconfig.transformation.KconfigPrompts;

import de.vill.model.Feature;
import de.vill.model.FeatureModel;
import de.vill.model.Group;
import de.vill.model.Group.GroupType;
import de.vill.model.constraint.Constraint;

// TODO Break up individual transformation rules and move to TransformKCtoFMUtil
public class KconfigModelOneWayGraphTransformer {
	
	private final EventBus emitTo;
	private final Level verbosity;
	
	private static final Logger LOGGER = LogManager.getLogger();

	/** The symbols of every or group. */
	private final List<List<KconfigNode>> orGroups = new ArrayList<>();

	// FIXME Use some wrapper class with bus+verbosity instead of explicitly giving access to the bus?
	protected KconfigModelOneWayGraphTransformer(EventBus bus, Level verbosity) {
		emitTo = bus;
		this.verbosity = verbosity;
	}

	// FIXME Maybe use some mock bus class?
	// Because we use the wrapper method "post", it's not an issue if the bus is set to `null`
	// This is required for the non-benchmarking KconfigOneWayTransformer
	protected KconfigModelOneWayGraphTransformer() {
		emitTo = null;
		this.verbosity = null;
	}

	/***
	 * This method is unused, for the one-way Kconfig transformation, we utilize the
	 * partial two-way transformation in KconfigTwoWayGraphTransformer.
	 */
	// Build a feature model using the data contained in a finalised TreeProcessor
	public static FeatureModel processGraph(KconfigGraph graph) {
		throw new UnsupportedOperationException("Dummy method, use partial two-way transformation instead!");
	}

	/***
	 * Transforms given FeatureModel `model` into a respective KconfigModel.
	 * 
	 * This is a one-way transformation, the resulting model might be difficult to transform back from,
	 * for example, due to expansion of nested choice blocks.
	 *  
	 * @param model Some UVL feature model
	 * @return The respective KconfigModel
	 */
	public KconfigModel processToGraph(FeatureModel model) {
		orGroups.clear();
		FormulaFactory f = new FormulaFactory();
		Feature root = model.getRootFeature();
		KconfigModelImpl kmodel = new KconfigModelImpl("0", root.getFeatureName());
		LOGGER.debug("Source model size: " + new FeatureModelStatistics().getVariabilityElementsCount(model));
		setAlwaysSelected(processFeature(root, null, kmodel.getInnerGraph()));
		//LOGGER.debug("State after processFeature call on innerGraph: " + kmodel.getInnerGraph().toString());
		// Attempt best-effort transformation for feature model constraints
		Set<Constraint> promptConstraints = KconfigPromptConditions.findConstraints(model, kmodel.getInnerGraph(), f);
		for (Constraint c : TraVarTUtils.getOwnConstraints(model)) {
			if (promptConstraints.contains(c)) {
				continue;
			}
			// Try to match format A -> Y, where A is a literal and Y is a term
			Formula constraintFormula = TraVarTUtils.buildFormulaFromConstraint(c, f);
			Formula cfNff = constraintFormula.nnf();
			if (constraintFormula.type() == FType.IMPL) {
				LOGGER.debug("Constraint is an implication, check if it's already in A -> Y form... " + constraintFormula.toString());
				var lhsNodes = TreeProcessor.extractNodes(((Implication) constraintFormula).left(), kmodel.getInnerGraph());
				// If the implication is already defined as A -> Y, simply attach formula to matching node
				if (lhsNodes.size() == 1) {
					LOGGER.debug("Form matched, adding dependency to " + lhsNodes.getFirst() + "...");
					kmodel.addDependency(lhsNodes.getFirst(), ((Implication) constraintFormula).right(), false);
					continue;
				}
				LOGGER.debug("Constraint is an implication, but left-hand side has multiple literals. Trying with NNF heuristic instead...");
			}
			if (cfNff.type() == FType.OR) {
				Or cfNffDj = (Or) cfNff;
				LOGGER.debug("NNF is a disjunction, trying to match single negated literal... " + cfNffDj.toString());
				List<Formula> negated = cfNffDj.stream().filter(e -> e instanceof Literal)
						.filter(e -> !((Literal) e).phase())
						.collect(Collectors.toList());
				if (negated.size() >= 1) {
					LOGGER.debug("Detected constraint with format A -> Y, where A is a literal and Y is a term");
					Literal lhsNegated = (Literal) negated.getFirst(); // Get first negated literal
					if (negated.size() > 1) {
						LOGGER.debug("Multiple possible implication forms (=" + negated.size() + "), chose "+ lhsNegated + " as left side...");
					}
					Formula rhs = f.or(cfNffDj.stream().filter(e -> e != lhsNegated).collect(Collectors.toList()));
					// After calculating rhs, negate lhs
					var lhs = lhsNegated.negate();
					LOGGER.debug("A is " + lhs.toString());
					LOGGER.debug("Y is " + rhs.toString());
					List<KconfigNode> lhsNodes = TreeProcessor.extractNodes(lhs, kmodel.getInnerGraph());
					if (lhsNodes.size() == 1) {
						boolean equivalency = f.implication(lhs, rhs).isEquivalentTo(constraintFormula);
						LOGGER.debug("NNF heuristic provided: " + constraintFormula.toString() + " is " + cfNffDj.toString() + ", which should matches to "
								+ f.implication(lhs, rhs) + " (equivalency: " + equivalency + ")");
						if (!equivalency) {
							LOGGER.warn("NNF heuristic's suggestion is not equivalent to actual constraint formula, ignoring!");							
						} else {
							LOGGER.debug("Adding dependency for " + lhsNodes.getFirst().getName() + ": " + constraintFormula.toString());
							kmodel.addDependency(lhsNodes.getFirst(), rhs, false);
						}
						// Skip debug message for non-matching clause
						continue;
					} else {
						throw new IllegalStateException("NNF heuristic inconsistent for constraint " + constraintFormula.toString() + ", model is broken!");
					}
				}
			}
			LOGGER.debug("Cannot transform constraint (no matching heuristic), ignoring " + constraintFormula.toString());
		}
		Set<String> constrained = TraVarTUtils.getOwnConstraints(model).stream()
				.flatMap(c -> TraVarTUtils.buildFormulaFromConstraint(c, f).variables().stream()).map(Variable::name)
				.collect(Collectors.toSet());
		for (List<KconfigNode> group : orGroups) {
			selectAtLeastOne(group, constrained, f);
		}
		for (KconfigNode node : kmodel.getNodes()) {
			node.close();
		}
		return kmodel;
	}

	/**
	 * Creates the symbol of a feature and everything below it.
	 *
	 * @param enclosing the choice that contains the feature, or null. Features below
	 *                  the current one are not part of this choice: they are written
	 *                  outside of it and depend on the current feature.
	 */
	private KconfigBooleanNode processFeature(Feature current, KconfigMenuNode enclosing, KconfigGraph graph) {
		FormulaFactory f = new FormulaFactory();
		KconfigBooleanNode initial = new KconfigBooleanNode(current.getFeatureName(), enclosing);
		KconfigPrompts.addToNode(current, initial);
		initial.setDefaults(KconfigDefaults.fromFeature(current));
		post(new NewFeatureEvent(Instant.now(), initial.getName(), this.hashCode()), Level.INFO);
		// An alternative group and the group cardinality [0..1] become a choice
		List<Group> choices = current.getChildren().stream()
				.filter(g -> g.GROUPTYPE == GroupType.ALTERNATIVE || KconfigChoiceGroups.isAtMostOne(g)).toList();
		for (int i = 0; i < choices.size(); i++) {
			// Avoid tristate config symbols, use boolean choice block for alt groups
			KconfigBooleanChoice node = new KconfigBooleanChoice("ALT_" + i + "_" + current.getFeatureName(), null);
			node.setOptional(KconfigChoiceGroups.isAtMostOne(choices.get(i)));
			// A choice without a prompt is never visible
			node.setPrompt(node.getName());
			post(new NewFeatureEvent(Instant.now(), node.getName(), this.hashCode()), Level.INFO);
			post(new OneToNTransformationEvent(Instant.now(), current.getFeatureName(), this.hashCode()), Level.DEBUG);
			graph.nodes().put(node.getName(), node);
			graph.dependencies().put(node, MutablePair.of(f.variable(initial.getName()), false));
			for (Feature feat : choices.get(i).getFeatures()) {
				node.addContent(processFeature(feat, node, graph));
			}
		}
		for (Group group : current.getChildren()) {
			if (group.GROUPTYPE == GroupType.OR) {
				List<KconfigNode> symbols = new ArrayList<>();
				for (Feature feature : group.getFeatures()) {
					KconfigNode child = processFeature(feature, null, graph);
					graph.dependencies().put(child, MutablePair.of(f.variable(initial.getName()), false));
					symbols.add(child);
				}
				orGroups.add(symbols);
				post(new AdditionalConstraintEvent(Instant.now(), current.getFeatureName(), this.hashCode(), 1), Level.DEBUG);
			}
		}
		if (TraVarTUtils.hasGroup(current, GroupType.OPTIONAL)) {
			// Flatten groups
			Set<Feature> optionalFeatures = TraVarTUtils.getChildren(current, GroupType.OPTIONAL);
			for (Feature feature : optionalFeatures) {
				KconfigNode child = processFeature(feature, null, graph);
				// Add B -> A forward dependency for each group member
				graph.dependencies().put(child, MutablePair.of(f.variable(initial.getName()), false));
			}
		}
		if (TraVarTUtils.hasGroup(current, GroupType.MANDATORY)) {
			// Flatten groups
			Set<Feature> mandatoryFeatures = TraVarTUtils.getChildren(current, GroupType.MANDATORY);
			for (Feature feature : mandatoryFeatures) {
				KconfigNode child = processFeature(feature, null, graph);
				setAlwaysSelected(child);
				graph.dependencies().put(child, MutablePair.of(f.variable(initial.getName()), false));
				post(new AdditionalConstraintEvent(Instant.now(), child.getName(), this.hashCode(), 1), Level.DEBUG);
			}
		}
		graph.nodes().put(current.getFeatureName(), initial);
		return initial;
	}
	
	/**
	 * The user cannot change the symbol, it is selected whenever its
	 * <code>depends on</code> lines are met. A <code>select</code> in the parent
	 * would not be enough: Kconfig ignores it if the <code>depends on</code> lines
	 * of the parent are not met.
	 */
	private static void setAlwaysSelected(KconfigNode node) {
		node.setPrompt(null);
		node.setPromptCondition(null);
		node.setDefaults(List.of("y"));
	}

	/**
	 * Makes sure that at least one symbol of an or group is selected: one of them is
	 * switched on as long as all others are off. It should not be part of a
	 * constraint, because then it cannot always be switched on.
	 */
	private static void selectAtLeastOne(List<KconfigNode> group, Set<String> constrained, FormulaFactory f) {
		KconfigNode last = group.reversed().stream().filter(n -> !constrained.contains(n.getName())).findFirst()
				.orElse(group.getLast());
		if (group.size() == 1) {
			setAlwaysSelected(last);
			return;
		}
		String others = KconfigExpressions.write(
				f.or(group.stream().filter(n -> n != last).map(n -> f.variable(n.getName())).toList()));
		if (last.getPrompt() != null && last.getPromptCondition() == null) {
			last.setPromptCondition(others);
			last.setDefaults(List.of("y"));
			return;
		}
		// The symbol already has its own rule for the case that the user cannot choose it
		if (last.getPromptCondition() != null) {
			last.setPromptCondition("(" + last.getPromptCondition() + ") && (" + others + ")");
		}
		List<String> defaults = new ArrayList<>(List.of("y if !(" + others + ")"));
		defaults.addAll(last.getDefaults());
		last.setDefaults(defaults);
	}

	// FIXME How to move this to an abstract superclass?
	private void post(IBenchmarkingEvent<?> event, Level visibility) {
		if (Objects.nonNull(emitTo) && (this.verbosity.compareTo(visibility) >= 0)) {
			emitTo.post(event);
		}
	}
}
