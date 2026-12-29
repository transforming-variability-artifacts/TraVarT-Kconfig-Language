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
package de.kit.kastel.travart.kconfig.transformation.roundtrip;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.logicng.formulas.Formula;
import org.logicng.formulas.FormulaFactory;

import at.jku.cps.travart.core.helpers.TraVarTUtils;
import de.kit.kastel.travart.kconfig.model.KconfigGraph;
import de.kit.kastel.travart.kconfig.model.KconfigMetadata;
import de.kit.kastel.travart.kconfig.model.KconfigMetadata.Kind;
import de.kit.kastel.travart.kconfig.model.KconfigNode;
import de.kit.kastel.travart.kconfig.transformation.KconfigChoiceGroups;
import de.kit.kastel.travart.kconfig.transformation.KconfigDefaults;
import de.kit.kastel.travart.kconfig.transformation.KconfigNumbersAndTexts;
import de.kit.kastel.travart.kconfig.transformation.KconfigPrompts;
import de.kit.kastel.travart.kconfig.transformation.oneway.FeatureDecisions;
import de.vill.model.Feature;
import de.vill.model.FeatureModel;
import de.vill.model.Group;
import de.vill.model.Group.GroupType;
import de.vill.model.building.VariableReference;
import de.vill.model.constraint.Constraint;
import de.vill.model.constraint.EquivalenceConstraint;
import de.vill.model.constraint.LiteralConstraint;
import de.vill.model.constraint.NotConstraint;
import de.vill.model.constraint.ParenthesisConstraint;

/**
 * Restores the structure of a feature model that was written in UVL and
 * transformed to Kconfig, with the help of its {@link KconfigMetadata}. The
 * configurations never change: when the Kconfig file was changed and the metadata
 * does not fit anymore, it is ignored with a warning.
 */
final class KconfigStructure {

	private static final Logger LOGGER = LogManager.getLogger();

	private static final Set<String> ATTRIBUTES_OF_HELPERS = Set.of("abstract", KconfigPrompts.PROMPT_ATTRIBUTE,
			KconfigDefaults.DEFAULT_ATTRIBUTE);

	private final FeatureModel model;
	private final Map<String, Feature> features;
	/** The constraints that contain an element with metadata. */
	private final Map<String, List<Constraint>> constraints = new HashMap<>();
	/** Only created if it is needed. */
	private FeatureDecisions decisions;

	private KconfigStructure(FeatureModel model, List<KconfigNode> nodes) {
		this.model = model;
		this.features = TraVarTUtils.getFeatureMapFromRoot(model.getRootFeature());
		nodes.forEach(n -> constraints.put(n.getName(), new ArrayList<>()));
		for (Constraint constraint : model.getConstraints()) {
			constraint.getReferences().stream().map(VariableReference::getIdentifier).distinct().filter(constraints::containsKey)
					.forEach(name -> constraints.get(name).add(constraint));
		}
	}

	/** @param graph the graph of the Kconfig file */
	static void restore(FeatureModel model, KconfigGraph graph) {
		List<KconfigNode> nodes = graph.nodes().values().stream().filter(n -> !n.getMetadata().isEmpty()).toList();
		if (nodes.isEmpty()) {
			return;
		}
		KconfigStructure structure = new KconfigStructure(model, nodes);
		List<KconfigNode> roots = nodes.stream().filter(n -> n.getMetadata().stream().anyMatch(m -> m.kind() == Kind.ROOT))
				.toList();
		// Without the root, the model is treated like one that came from Kconfig, and there a group needs its choice
		if (roots.size() != 1 || !structure.isOnlyChildOfRoot(roots.getFirst())) {
			LOGGER.warn("The metadata of the Kconfig file is ignored, because there is not exactly one symbol for the root that contains all others");
			return;
		}
		for (KconfigNode node : nodes) {
			node.getMetadata().stream().filter(m -> m.kind() != Kind.ROOT).forEach(m -> structure.removeHelper(node, m));
		}
		structure.restoreRoot(roots.getFirst());
	}

	private boolean isOnlyChildOfRoot(KconfigNode node) {
		List<Group> groups = model.getRootFeature().getChildren();
		return groups.size() == 1 && groups.getFirst().GROUPTYPE == GroupType.MANDATORY
				&& groups.getFirst().getFeatures().size() == 1
				&& groups.getFirst().getFeatures().getFirst().getFeatureName().equals(node.getName());
	}

	private void restoreRoot(KconfigNode node) {
		Feature added = model.getRootFeature();
		Feature root = features.get(node.getName());
		root.setParentGroup(null);
		model.getFeatureMap().remove(added.getFeatureName());
		TraVarTUtils.setRoot(model, root);
		if (node.getPrompt() == null && node.getDefaults().equals(List.of("y"))) {
			// Only Kconfig needs this to switch the root on
			root.getAttributes().remove(KconfigDefaults.DEFAULT_ATTRIBUTE);
			TraVarTUtils.setHidden(root, false);
		}
		Object title = TraVarTUtils.getAttributeValue(added, KconfigModelTwoWayGraphTransformer.MAIN_MENU_ATTRIBUTE);
		if (title != null) {
			TraVarTUtils.addAttribute(root, KconfigModelTwoWayGraphTransformer.MAIN_MENU_ATTRIBUTE, title);
		}
	}

	/** The group of the choice becomes a group of the feature above it. */
	private void removeHelper(KconfigNode node, KconfigMetadata metadata) {
		Feature helper = features.get(node.getName());
		Constraint condition = findCondition(node.getName());
		if (!fits(helper, metadata) || !canBeReplaced(helper, metadata, condition)) {
			LOGGER.warn("The metadata \"{}\" does not fit to the choice {}, it is ignored", metadata, node.getName());
			return;
		}
		Feature parent = helper.getParentFeature();
		Group group = helper.getChildren().getFirst();
		Group old = helper.getParentGroup();
		old.getFeatures().removeIf(f -> f == helper);
		if (old.getFeatures().isEmpty()) {
			parent.getChildren().removeIf(g -> g == old);
		}
		model.getFeatureMap().remove(helper.getFeatureName());
		model.getOwnConstraints().removeIf(c -> c == condition);
		parent.addChildren(group);
		group.setParentFeature(parent);
		KconfigDefaults.move(helper, parent);
	}

	private static boolean fits(Feature helper, KconfigMetadata metadata) {
		return helper != null && helper.getParentFeature() != null
				&& helper.getParentFeature().getFeatureName().equals(metadata.feature())
				&& ATTRIBUTES_OF_HELPERS.containsAll(helper.getAttributes().keySet()) && helper.getChildren().size() == 1
				&& (metadata.kind() == Kind.ALTERNATIVE ? KconfigChoiceGroups.isExactlyOne(helper.getChildren().getFirst())
						: KconfigChoiceGroups.isAtMostOne(helper.getChildren().getFirst()));
	}

	/**
	 * Returns the constraint that decides when the choice is there (rule 2.2.5), for
	 * example <code>CH &lt;=&gt; A | B</code> or <code>!CH</code>, or null.
	 */
	private Constraint findCondition(String name) {
		return constraints.get(name).stream().filter(c -> c instanceof EquivalenceConstraint e && isLiteral(e.getLeft(), name)
				|| c instanceof NotConstraint n && isLiteral(n.getContent(), name)).findFirst().orElse(null);
	}

	private static boolean isLiteral(Constraint constraint, String name) {
		return constraint instanceof ParenthesisConstraint p ? isLiteral(p.getContent(), name)
				: constraint instanceof LiteralConstraint l && l.getReference().getIdentifier().equals(name);
	}

	/**
	 * Without the choice, only the feature above it decides if the group is there. For
	 * an alternative group, this is the same if the choice is always there together
	 * with this feature. The conditions of the symbols are still constraints.
	 */
	private boolean canBeReplaced(Feature helper, KconfigMetadata metadata, Constraint condition) {
		String name = helper.getFeatureName();
		if (constraints.get(name).stream().anyMatch(c -> c != condition)) {
			return false;
		}
		if (helper.getParentGroup().GROUPTYPE == GroupType.MANDATORY && condition == null) {
			return true;
		}
		return helper.getParentGroup().GROUPTYPE == GroupType.OPTIONAL && condition != null
				&& (metadata.kind() == Kind.AT_MOST_ONE || decisions().isAlwaysSelected(name)
						|| decisions().isNeverSelected(helper.getParentFeature().getFeatureName())
						|| decisions().isSelectedWithParent(helper));
	}

	/** Restoring other choices does not change the decisions, so they are only calculated once. */
	private FeatureDecisions decisions() {
		if (decisions == null) {
			FormulaFactory f = new FormulaFactory();
			// Without the comparisons, more configurations are possible, so nothing is restored by mistake
			List<Formula> constraints = model.getConstraints().stream().filter(c -> !KconfigNumbersAndTexts.containsComparison(c))
					.map(c -> TraVarTUtils.buildFormulaFromConstraint(c, f)).filter(Objects::nonNull).collect(Collectors.toList());
			decisions = new FeatureDecisions(model, constraints, List.of(), f);
		}
		return decisions;
	}
}
