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
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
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

	// A feature of an or group has two symbols, so constraints need an expression instead of its name
	private final Map<Variable, Formula> substitutions = new HashMap<>();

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
		substitutions.clear();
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
		// Substitute dependency expressions according to submap
		for (Map.Entry<KconfigNode, Collection<MutablePair<Formula, Boolean>>> deps : kmodel.getDependencies()
				.entrySet()) {
			for (MutablePair<Formula, Boolean> exp : deps.getValue()) {
				Formula subExp = f.importFormula(exp.getLeft());
				for (Map.Entry<Variable, Formula> substitution : substitutions.entrySet()) {
					if (substitution.getValue().containsVariable(deps.getKey().getName())) {
						continue;
					}
					// Not very robust, but seems to work... for now
					// In general, avoid substituting if the source node occurs on the rhs of the substitution tuple
					// Need to import as substitution was built by transformation formula factory
					subExp = subExp.substitute((Variable) f.importFormula(substitution.getKey()), f.importFormula(substitution.getValue()));
				}
				exp.setLeft(subExp);
			}
		}
		for (KconfigNode node : kmodel.getNodes()) {
			node.close();
		}
		return kmodel;
	}

	// TODO Support feature models with multi-group features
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
			KconfigBooleanChoice node = new KconfigBooleanChoice("ALT_" + i + "_" + current.getFeatureName(), enclosing);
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
		if (TraVarTUtils.hasGroup(current, GroupType.OR)) {
			// Do this per group
			for (int i = 0; i < TraVarTUtils.countGroup(current, GroupType.OR); i++) {
				// FIXME Unclear how node enclosures are defined for the group-specific choice blocks
				KconfigBooleanChoice node = new KconfigBooleanChoice("CH_" + i + "_" + current.getFeatureName(), null);
				node.setPrompt(node.getName());
				post(new NewFeatureEvent(Instant.now(), node.getName(), this.hashCode()), Level.INFO);
				post(new OneToNTransformationEvent(Instant.now(), current.getFeatureName(), this.hashCode()), Level.DEBUG);
				graph.nodes().put(node.getName(), node);
				// FIXME Use substitutions instead of defaulting to `initial`
				graph.dependencies().put(node, MutablePair.of(f.variable(initial.getName()), false));
				// FIXME nodeOptions should be a menuconfig node
				KconfigBooleanNode nodeOptions = new KconfigBooleanNode("CH_" + i + "_" + current.getFeatureName() + "_OPT", null);
				post(new NewFeatureEvent(Instant.now(), nodeOptions.getName(), this.hashCode()), Level.INFO);
				graph.nodes().put(nodeOptions.getName(), nodeOptions);
				// Abstract parent for nth selections depend on `false`, only visible after a 1st choice is met!
				graph.dependencies().put(nodeOptions, MutablePair.of(f.falsum(), false));
				post(new AdditionalConstraintEvent(Instant.now(), nodeOptions.getName(), this.hashCode(), 1), Level.DEBUG);
				// Create a boolean config symbol for each feature contained in the OR group
				for (Feature childFeature : TraVarTUtils.getGroup(current, GroupType.OR, i).getFeatures()) {
					post(new OneToNTransformationEvent(Instant.now(), childFeature.getFeatureName(), this.hashCode()), Level.DEBUG);
					KconfigBooleanNode firstChoice = processFeature(childFeature, node, graph);
					//post(new NewFeatureEvent(Instant.now(), firstChoice.getName(), this.hashCode()), Level.INFO);
					node.addContent(firstChoice);
					// After a first choice was met, make the parent node for nth selections visible
					graph.dependencies().put(firstChoice, MutablePair.of(f.variable(nodeOptions.getName()), true));
					post(new AdditionalConstraintEvent(Instant.now(), firstChoice.getName(), this.hashCode(), 1), Level.DEBUG);
					KconfigBooleanNode optNode = new KconfigBooleanNode("OPT_" + childFeature.getFeatureName(), null);
					optNode.setPrompt(firstChoice.getPrompt());
					optNode.setPromptCondition(firstChoice.getPromptCondition());
					post(new NewFeatureEvent(Instant.now(), optNode.getName(), this.hashCode()), Level.INFO);
					graph.nodes().put(optNode.getName(), optNode);
					graph.dependencies().put(optNode, MutablePair.of(f.not(f.variable(firstChoice.getName())), false));
					graph.dependencies().put(optNode, MutablePair.of(f.variable(nodeOptions.getName()), false));
					post(new AdditionalConstraintEvent(Instant.now(), optNode.getName(), this.hashCode(), 2), Level.DEBUG);
					// For each processed feature, add a formula mapping entry
					substitutions.put(f.variable(childFeature.getFeatureName()),
							f.or(List.of(f.variable(firstChoice.getName()), f.variable(optNode.getName()))));
				}
			}
		}
		if (TraVarTUtils.hasGroup(current, GroupType.OPTIONAL)) {
			// Flatten groups
			Set<Feature> optionalFeatures = TraVarTUtils.getChildren(current, GroupType.OPTIONAL);
			for (Feature feature : optionalFeatures) {
				KconfigNode child = processFeature(feature, enclosing, graph);
				// Add B -> A forward dependency for each group member
				graph.dependencies().put(child, MutablePair.of(f.variable(initial.getName()), false));
			}
		}
		if (TraVarTUtils.hasGroup(current, GroupType.MANDATORY)) {
			// Flatten groups
			Set<Feature> mandatoryFeatures = TraVarTUtils.getChildren(current, GroupType.MANDATORY);
			for (Feature feature : mandatoryFeatures) {
				KconfigNode child = processFeature(feature, enclosing, graph);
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

	// FIXME How to move this to an abstract superclass?
	private void post(IBenchmarkingEvent<?> event, Level visibility) {
		if (Objects.nonNull(emitTo) && (this.verbosity.compareTo(visibility) >= 0)) {
			emitTo.post(event);
		}
	}
}
