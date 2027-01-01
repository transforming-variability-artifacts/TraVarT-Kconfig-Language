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

import at.jku.cps.travart.core.FeatureModelStatistics;
import at.jku.cps.travart.core.common.ITransformationObserver;
import at.jku.cps.travart.core.helpers.TraVarTUtils;
import at.jku.cps.travart.core.helpers.UVLTexts;
import de.kit.kastel.travart.kconfig.model.KconfigGraph;
import de.kit.kastel.travart.kconfig.model.KconfigMetadata;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import de.kit.kastel.travart.kconfig.model.KconfigModelImpl;
import de.kit.kastel.travart.kconfig.model.KconfigNode;
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigBooleanChoice;
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigChoice;
import de.kit.kastel.travart.kconfig.model.nodes.menu.KconfigMenuNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigBooleanNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigHexNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigIntNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigStringNode;
import de.kit.kastel.travart.kconfig.transformation.KconfigChoiceGroups;
import de.kit.kastel.travart.kconfig.transformation.KconfigDefaults;
import de.kit.kastel.travart.kconfig.transformation.KconfigFeatureText;
import de.kit.kastel.travart.kconfig.transformation.KconfigNames;
import de.kit.kastel.travart.kconfig.transformation.KconfigNumbersAndTexts;
import de.kit.kastel.travart.kconfig.transformation.KconfigPromptConditions;
import de.kit.kastel.travart.kconfig.transformation.KconfigPrompts;
import de.vill.model.Cardinality;
import de.vill.model.Feature;
import de.vill.model.FeatureModel;
import de.vill.model.FeatureType;
import de.vill.model.Group;
import de.vill.model.Group.GroupType;
import de.vill.model.constraint.Constraint;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.commons.lang3.tuple.MutablePair;
import org.apache.commons.lang3.tuple.Pair;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.logicng.formulas.Formula;
import org.logicng.formulas.FormulaFactory;

/** Transforms models that were written in UVL to Kconfig. */
// TODO Break up individual transformation rules and move to TransformKCtoFMUtil
public class KconfigModelOneWayGraphTransformer {

    private final ITransformationObserver observer;
    private final String nameReplacement;
    /** The choices that are created for a group, with the name of its feature. */
    private final List<Pair<KconfigChoice, String>> helperChoices = new ArrayList<>();
    /** The features of all groups that Kconfig cannot express, with the position of the group. */
    private final List<Pair<Feature, Integer>> membersOfOtherGroups = new ArrayList<>();

    private boolean isRoundTrip = false;
    private Set<String> featureNames = Set.of();

    private static final Logger LOGGER = LogManager.getLogger();

    /**
     * @param observer        is told about new nodes, split features and additional
     *                        constraints, or null
     * @param nameReplacement replaces every character of a UVL name that is not
     *                        allowed in Kconfig
     */
    protected KconfigModelOneWayGraphTransformer(ITransformationObserver observer, String nameReplacement) {
        this.observer = observer == null ? new ITransformationObserver() {} : observer;
        this.nameReplacement = nameReplacement;
    }

    protected KconfigModelOneWayGraphTransformer(String nameReplacement) {
        this(null, nameReplacement);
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
        return processToGraph(model, false);
    }

    /** @param isRoundTrip whether the result contains the metadata that the way back needs */
    KconfigModel processToGraph(FeatureModel model, boolean isRoundTrip) {
        this.isRoundTrip = isRoundTrip;
        FormulaFactory f = new FormulaFactory();
        Feature root = model.getRootFeature();
        KconfigChoiceGroups.warnAboutCopies(root);
        KconfigModelImpl kmodel = new KconfigModelImpl("0", root.getFeatureName());
        featureNames = TraVarTUtils.getFeatureMapFromRoot(root).keySet();
        LOGGER.debug("Source model size: " + new FeatureModelStatistics().getVariabilityElementsCount(model));
        KconfigConstraintPlacement.setAlwaysSelected(processFeature(root, null, kmodel.getInnerGraph()));
        // LOGGER.debug("State after processFeature call on innerGraph: " + kmodel.getInnerGraph().toString());
        // These constraints only repeat the conditions of the prompts
        Map<String, KconfigNode> values = createValues(kmodel.getInnerGraph(), model);
        Set<Constraint> promptConstraints =
                KconfigPromptConditions.findConstraints(model, FeatureValues.addTo(kmodel.getInnerGraph(), values), f);
        KconfigNames names = new KconfigNames(kmodel.getInnerGraph(), nameReplacement);
        values.keySet().stream()
                .filter(name -> needsCheck(TraVarTUtils.getFeature(model, name)))
                .forEach(names::addCheck);
        KconfigConstraintPlacement placement = new KconfigConstraintPlacement(
                model, kmodel.getInnerGraph(), promptConstraints, new FeatureValues(values, names, f), names, f);
        placement.write();
        names.rename(kmodel.getInnerGraph());
        values.forEach((name, value) -> addValue(name, value, kmodel.getInnerGraph(), names, f));
        if (isRoundTrip) {
            addMetadata(root, kmodel.getInnerGraph(), names);
            KconfigNode rootSymbol = kmodel.getInnerGraph().nodes().get(names.of(root.getFeatureName()));
            placement
                    .notExpressed()
                    .forEach(c -> rootSymbol.addMetadata(KconfigMetadata.constraint(UVLTexts.writeConstraint(c))));
        }
        for (KconfigNode node : kmodel.getNodes()) {
            node.close();
        }
        return kmodel;
    }

    private void addMetadata(Feature root, KconfigGraph graph, KconfigNames names) {
        graph.nodes().get(names.of(root.getFeatureName())).setMetadata(List.of(KconfigMetadata.root()));
        helperChoices.forEach(c -> {
            String parent = names.of(c.getRight());
            c.getLeft()
                    .setMetadata(List.of(
                            c.getLeft().isOptional()
                                    ? KconfigMetadata.cardinality(new Cardinality(0, 1), parent, 1)
                                    : KconfigMetadata.alternative(parent)));
        });
        membersOfOtherGroups.forEach(m -> {
            Group group = m.getLeft().getParentGroup();
            String parent = names.of(m.getLeft().getParentFeature().getFeatureName());
            graph.nodes()
                    .get(names.of(m.getLeft().getFeatureName()))
                    .setMetadata(List.of(
                            group.GROUPTYPE == GroupType.OR
                                    ? KconfigMetadata.or(parent, m.getRight())
                                    : KconfigMetadata.cardinality(group.getCardinality(), parent, m.getRight())));
        });
        TraVarTUtils.getFeatureMapFromRoot(root).values().forEach(feature -> addFeatureText(feature, graph, names));
    }

    /** Most features do not need this, because the symbol already contains everything. */
    private void addFeatureText(Feature feature, KconfigGraph graph, KconfigNames names) {
        String name = feature.getFeatureName();
        KconfigNode symbol = graph.nodes().get(names.of(name));
        List<String> defaults = helperChoices.stream()
                .filter(c -> c.getRight().equals(name))
                .flatMap(c -> c.getLeft().getDefaults().stream())
                .toList();
        if (!KconfigFeatureText.isRestored(feature, symbol, defaults)) {
            symbol.addMetadata(KconfigMetadata.feature(UVLTexts.writeFeature(feature)));
        }
        if (!names.ofValue(name).equals(names.of(name))) {
            graph.nodes().get(names.ofValue(name)).addMetadata(KconfigMetadata.value(symbol.getName()));
        }
    }

    /** Creates the symbols for the values of Integer and String features. */
    private Map<String, KconfigNode> createValues(KconfigGraph graph, FeatureModel model) {
        Map<String, KconfigNode> values = new LinkedHashMap<>();
        for (String name : graph.nodes().keySet()) {
            Feature feature = TraVarTUtils.getFeature(model, name);
            if (feature == null) {
                continue; // A choice
            }
            if (feature.getFeatureType() == FeatureType.REAL) {
                LOGGER.warn("Kconfig has no numbers with decimal places, the value of {} is lost", name);
            }
            KconfigNumbersAndTexts.createNode(feature, null).ifPresent(value -> {
                addPrompt(feature, value);
                List<String> defaults = new ArrayList<>(KconfigDefaults.fromFeature(feature));
                if (value instanceof KconfigStringNode) {
                    defaults = new ArrayList<>(KconfigDefaults.quote(defaults, featureNames));
                }
                if (value instanceof KconfigIntNode
                        && (defaults.isEmpty() || defaults.getLast().contains(" if "))) {
                    // Otherwise the user has to enter a number before the file is valid
                    defaults.add(value instanceof KconfigHexNode ? "0x0" : "0");
                }
                value.setDefaults(defaults);
                values.put(name, value);
            });
        }
        return values;
    }

    /**
     * With ROUNDTRIP, the attributes <code>visible</code> and <code>hidden</code> were
     * created on the way back from Kconfig. The constraints say the same, and they are
     * the ones that are written. Otherwise, a condition could be lost when another
     * constraint is written to the same symbol.
     */
    private void addPrompt(Feature feature, KconfigNode node) {
        if (isRoundTrip) {
            Object prompt = TraVarTUtils.getAttributeValue(feature, KconfigPrompts.PROMPT_ATTRIBUTE);
            node.setPrompt(prompt == null ? feature.getFeatureName() : prompt.toString());
        } else {
            KconfigPrompts.addToNode(feature, node);
        }
    }

    /** A number or text that is always there with its parent does not need a second symbol. */
    private static boolean needsCheck(Feature feature) {
        return feature.getParentGroup() == null
                || feature.getParentGroup().GROUPTYPE != GroupType.MANDATORY
                || !feature.getChildren().isEmpty();
    }

    /**
     * The feature has a bool symbol until now. The symbol with the value depends on
     * it, or replaces it.
     */
    private void addValue(String name, KconfigNode value, KconfigGraph graph, KconfigNames names, FormulaFactory f) {
        value.setName(names.ofValue(name));
        if (names.of(name).equals(names.ofValue(name))) {
            KconfigNode selection = graph.nodes().remove(value.getName());
            List<MutablePair<Formula, Boolean>> conditions =
                    List.copyOf(graph.dependencies().remove(selection));
            graph.nodes().put(value.getName(), value);
            conditions.forEach(c -> graph.dependencies().put(value, c));
            return;
        }
        graph.nodes().put(value.getName(), value);
        graph.dependencies().put(value, MutablePair.of(f.variable(names.of(name)), false));
        observer.elementAdded(names.of(name));
        observer.elementSplit(name);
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
        addPrompt(current, initial);
        if (current.getFeatureType() == null || current.getFeatureType() == FeatureType.BOOL) {
            // A bool symbol cannot have the default value of a number or text
            initial.setDefaults(KconfigDefaults.fromFeature(current));
        }
        observer.elementAdded(initial.getName());
        // An alternative group and the group cardinalities [1..1] and [0..1] become a choice
        List<Group> choices = current.getChildren().stream()
                .filter(g -> KconfigChoiceGroups.isExactlyOne(g) || KconfigChoiceGroups.isAtMostOne(g))
                .toList();
        for (int i = 0; i < choices.size(); i++) {
            // Avoid tristate config symbols, use boolean choice block for alt groups
            KconfigBooleanChoice node = new KconfigBooleanChoice(createHelperName(i, current), null);
            node.setOptional(KconfigChoiceGroups.isAtMostOne(choices.get(i)));
            // A choice without a prompt is never visible
            node.setPrompt(node.getName());
            observer.elementAdded(node.getName());
            observer.elementSplit(current.getFeatureName());
            graph.nodes().put(node.getName(), node);
            helperChoices.add(Pair.of(node, current.getFeatureName()));
            graph.dependencies().put(node, MutablePair.of(f.variable(initial.getName()), false));
            for (Feature feat : choices.get(i).getFeatures()) {
                node.addContent(processFeature(feat, node, graph));
            }
            moveDefaults(initial, node);
        }
        Map<String, Integer> positions = new HashMap<>();
        for (Group group : current.getChildren()) {
            // KconfigConstraintPlacement adds how many features are needed or possible
            if (group.GROUPTYPE == GroupType.OR || KconfigChoiceGroups.isOtherCardinality(group)) {
                int position = positions.merge(
                        group.GROUPTYPE == GroupType.OR
                                ? "or"
                                : group.getCardinality().toString(),
                        1,
                        Integer::sum);
                for (Feature feature : group.getFeatures()) {
                    membersOfOtherGroups.add(Pair.of(feature, position));
                    KconfigNode child = processFeature(feature, null, graph);
                    graph.dependencies().put(child, MutablePair.of(f.variable(initial.getName()), false));
                }
                observer.constraintAdded(current.getFeatureName());
            }
        }
        if (TraVarTUtils.hasGroup(current, GroupType.OPTIONAL)) {
            for (Feature feature : featuresOf(current, GroupType.OPTIONAL)) {
                KconfigNode child = processFeature(feature, null, graph);
                // Add B -> A forward dependency for each group member
                graph.dependencies().put(child, MutablePair.of(f.variable(initial.getName()), false));
            }
        }
        if (TraVarTUtils.hasGroup(current, GroupType.MANDATORY)) {
            for (Feature feature : featuresOf(current, GroupType.MANDATORY)) {
                KconfigNode child = processFeature(feature, null, graph);
                KconfigConstraintPlacement.setAlwaysSelected(child);
                graph.dependencies().put(child, MutablePair.of(f.variable(initial.getName()), false));
                observer.constraintAdded(child.getName());
            }
        }
        graph.nodes().put(current.getFeatureName(), initial);
        return initial;
    }

    /**
     * Returns the features of all groups of this type in the order of the model. A set
     * of features is not possible: the hash of a feature with a constraint about itself
     * never ends.
     */
    private static List<Feature> featuresOf(Feature parent, GroupType type) {
        return parent.getChildren().stream()
                .filter(g -> g.GROUPTYPE == type)
                .flatMap(g -> g.getFeatures().stream())
                .toList();
    }

    /** The model can already have a feature with this name, for example after the way back from Kconfig. */
    private String createHelperName(int index, Feature feature) {
        String name = "ALT_" + index + "_" + feature.getFeatureName();
        while (featureNames.contains(name)) {
            name += "_";
        }
        return name;
    }

    /** The default value of a choice is one of its symbols, for example <code>A if X</code>. */
    private static void moveDefaults(KconfigNode symbol, KconfigChoice choice) {
        Set<String> members =
                choice.getContents().stream().map(KconfigNode::getName).collect(Collectors.toSet());
        Map<Boolean, List<String>> defaults = symbol.getDefaults().stream()
                .collect(Collectors.partitioningBy(d -> members.contains(d.split(" if ", 2)[0])));
        choice.setDefaults(defaults.get(true));
        symbol.setDefaults(defaults.get(false));
    }
}
