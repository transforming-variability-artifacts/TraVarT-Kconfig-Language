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
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.commons.lang3.tuple.MutablePair;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.logicng.formulas.FormulaFactory;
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
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigChoice;
import de.kit.kastel.travart.kconfig.model.nodes.menu.KconfigMenuNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigBooleanNode;
import de.kit.kastel.travart.kconfig.parser.TreeProcessor;
import de.kit.kastel.travart.kconfig.transformation.KconfigChoiceGroups;
import de.kit.kastel.travart.kconfig.transformation.KconfigDefaults;
import de.kit.kastel.travart.kconfig.transformation.KconfigNames;
import de.kit.kastel.travart.kconfig.transformation.KconfigPromptConditions;
import de.kit.kastel.travart.kconfig.transformation.KconfigPrompts;

import de.vill.model.Feature;
import de.vill.model.FeatureModel;
import de.vill.model.FeatureType;
import de.vill.model.Group;
import de.vill.model.Group.GroupType;
import de.vill.model.constraint.Constraint;

// TODO Break up individual transformation rules and move to TransformKCtoFMUtil
public class KconfigModelOneWayGraphTransformer {
	
	private final EventBus emitTo;
	private final Level verbosity;
	private final String nameReplacement;
	
	private static final Logger LOGGER = LogManager.getLogger();

	// FIXME Use some wrapper class with bus+verbosity instead of explicitly giving access to the bus?
	protected KconfigModelOneWayGraphTransformer(EventBus bus, Level verbosity, String nameReplacement) {
		emitTo = bus;
		this.verbosity = verbosity;
		this.nameReplacement = nameReplacement;
	}

	// FIXME Maybe use some mock bus class?
	// Because we use the wrapper method "post", it's not an issue if the bus is set to `null`
	// This is required for the non-benchmarking KconfigOneWayTransformer
	protected KconfigModelOneWayGraphTransformer(String nameReplacement) {
		this(null, null, nameReplacement);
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
		FormulaFactory f = new FormulaFactory();
		Feature root = model.getRootFeature();
		KconfigModelImpl kmodel = new KconfigModelImpl("0", root.getFeatureName());
		LOGGER.debug("Source model size: " + new FeatureModelStatistics().getVariabilityElementsCount(model));
		KconfigConstraintPlacement.setAlwaysSelected(processFeature(root, null, kmodel.getInnerGraph()));
		//LOGGER.debug("State after processFeature call on innerGraph: " + kmodel.getInnerGraph().toString());
		// These constraints only repeat the conditions of the prompts
		Set<Constraint> promptConstraints = KconfigPromptConditions.findConstraints(model, kmodel.getInnerGraph(), f);
		KconfigNames names = new KconfigNames(kmodel.getInnerGraph(), nameReplacement);
		new KconfigConstraintPlacement(model, kmodel.getInnerGraph(), promptConstraints, names, f).write();
		names.rename(kmodel.getInnerGraph());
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
		if (current.getFeatureType() == null || current.getFeatureType() == FeatureType.BOOL) {
			// A bool symbol cannot have the default value of a number or text
			initial.setDefaults(KconfigDefaults.fromFeature(current));
		}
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
			moveDefaults(initial, node);
		}
		for (Group group : current.getChildren()) {
			if (group.GROUPTYPE == GroupType.OR) {
				for (Feature feature : group.getFeatures()) {
					KconfigNode child = processFeature(feature, null, graph);
					graph.dependencies().put(child, MutablePair.of(f.variable(initial.getName()), false));
				}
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
				KconfigConstraintPlacement.setAlwaysSelected(child);
				graph.dependencies().put(child, MutablePair.of(f.variable(initial.getName()), false));
				post(new AdditionalConstraintEvent(Instant.now(), child.getName(), this.hashCode(), 1), Level.DEBUG);
			}
		}
		graph.nodes().put(current.getFeatureName(), initial);
		return initial;
	}
	
	/** The default value of a choice is one of its symbols, for example <code>A if X</code>. */
	private static void moveDefaults(KconfigNode symbol, KconfigChoice choice) {
		Set<String> members = choice.getContents().stream().map(KconfigNode::getName).collect(Collectors.toSet());
		Map<Boolean, List<String>> defaults = symbol.getDefaults().stream()
				.collect(Collectors.partitioningBy(d -> members.contains(d.split(" if ", 2)[0])));
		choice.setDefaults(defaults.get(true));
		symbol.setDefaults(defaults.get(false));
	}

	// FIXME How to move this to an abstract superclass?
	private void post(IBenchmarkingEvent<?> event, Level visibility) {
		if (Objects.nonNull(emitTo) && (this.verbosity.compareTo(visibility) >= 0)) {
			emitTo.post(event);
		}
	}
}
