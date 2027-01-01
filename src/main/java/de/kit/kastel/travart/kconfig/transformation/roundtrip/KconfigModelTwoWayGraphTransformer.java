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

import at.jku.cps.travart.core.exception.NotSupportedVariabilityTypeException;
import at.jku.cps.travart.core.factory.impl.CoreModelFactory;
import at.jku.cps.travart.core.helpers.TraVarTUtils;
import de.kit.kastel.travart.kconfig.model.KconfigGraph;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import de.kit.kastel.travart.kconfig.model.KconfigModelImpl;
import de.kit.kastel.travart.kconfig.model.KconfigNode;
import de.kit.kastel.travart.kconfig.model.KconfigUnknownNode;
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigBooleanChoice;
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigChoice;
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigTristateChoice;
import de.kit.kastel.travart.kconfig.model.nodes.menu.KconfigMenuNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigBooleanNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigModuleNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigTristateNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigValueNode;
import de.kit.kastel.travart.kconfig.parser.KconfigComparison;
import de.kit.kastel.travart.kconfig.parser.KconfigExpressions;
import de.kit.kastel.travart.kconfig.parser.TreeProcessor;
import de.kit.kastel.travart.kconfig.transformation.KconfigChoiceGroups;
import de.kit.kastel.travart.kconfig.transformation.KconfigDefaults;
import de.kit.kastel.travart.kconfig.transformation.KconfigIfBlocks;
import de.kit.kastel.travart.kconfig.transformation.KconfigModules;
import de.kit.kastel.travart.kconfig.transformation.KconfigNames;
import de.kit.kastel.travart.kconfig.transformation.KconfigNumbersAndTexts;
import de.kit.kastel.travart.kconfig.transformation.KconfigPromptConditions;
import de.kit.kastel.travart.kconfig.transformation.KconfigPrompts;
import de.kit.kastel.travart.kconfig.transformation.KconfigUndefinedSymbols;
import de.vill.model.Feature;
import de.vill.model.FeatureModel;
import de.vill.model.Group;
import de.vill.model.Group.GroupType;
import de.vill.model.constraint.Constraint;
import de.vill.model.constraint.ImplicationConstraint;
import java.util.Collection;
import java.util.EnumSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.tuple.MutablePair;
import org.apache.commons.lang3.tuple.Pair;
import org.apache.logging.log4j.Level;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.logicng.formulas.Formula;
import org.logicng.formulas.FormulaFactory;
import org.logicng.formulas.Literal;
import org.logicng.formulas.Variable;

/** Transforms Kconfig models to UVL, and restores them from the UVL model of the strategy ROUNDTRIP. */
// Break up individual transformation rules and move to TransformKCtoFMUtil
public class KconfigModelTwoWayGraphTransformer {

    private static final String TRISTATE_ATTRIBUTE_NAME = "active";

    private static final String OPTIONAL_ATTRIBUTE = "optionalChoice";

    private static final String SELECT_MARKER = "hasSelectDep";

    private static final String NAMED_ATTRIBUTE = "named";

    static final String MAIN_MENU_ATTRIBUTE = "mainmenu";
    private static final String MODEL_NAME_ATTRIBUTE = "name";
    /**
     * The name of the root feature. Kconfig does not allow the character - in the name
     * of a symbol, so no symbol can have the same name.
     */
    public static final String ROOT_NODE_NAME = "Kconfig-Root";
    /** The name of the root in UVL files from older versions. */
    private static final String OLD_ROOT_NODE_NAME = "Kconfig";

    private static final Set<GroupType> CHOICE_GROUPS =
            EnumSet.of(GroupType.ALTERNATIVE, GroupType.OR, GroupType.GROUP_CARDINALITY);

    private static final Logger LOGGER = LogManager.getLogger();

    private KconfigModelTwoWayGraphTransformer() {}

    /***
     * Transform given IKconfigModel into a FeatureModel. Transformation done with
     * underlying KconfigGraph. Model metadata copied into root feature of the
     * generated feature model.
     *
     * @param isRoundTrip whether the feature model stores everything that the way back
     *                    needs to write the same file again, for example the if blocks
     *                    or the type of a tristate symbol
     */
    // Build a feature model using the data contained in a finalised TreeProcessor
    public static FeatureModel processGraph(KconfigModel model, boolean isRoundTrip) {
        KconfigGraph original = isRoundTrip
                ? KconfigUndefinedSymbols.removeSelects(model.getInnerGraph())
                : KconfigUndefinedSymbols.replace(model.getInnerGraph());
        KconfigUndefinedSymbols.findSelectsInChoices(model.getInnerGraph())
                .forEach(text -> LOGGER.warn("Error in the Kconfig file: {}. As in Kconfig, this has no effect", text));
        KconfigGraph graph = KconfigModules.addTo(original);
        KconfigUnmetDependencies.find(graph, original)
                .forEach(text -> LOGGER.warn(
                        "Error in the Kconfig file: {}. The feature model only allows it if both are met", text));
        // Initialize factory
        CoreModelFactory factory = CoreModelFactory.getInstance();
        FormulaFactory ffactory = KconfigExpressions.createFactory();
        // First step: Initialize new feature model and convert nodes to features
        FeatureModel fm = factory.create();
        // Create the root node
        Feature root = factory.createFeature(ROOT_NODE_NAME);
        if (isRoundTrip) {
            TraVarTUtils.addAttribute(root, MODEL_NAME_ATTRIBUTE, model.getName());
            // These might be set to null if working with an in-place roundtrip transformation, etc.
            // FIXME Find less smelly solution to prevent crashes due to null attributes
            if (Objects.nonNull(model.getSourceFile())) {
                LOGGER.log(Level.DEBUG, "Setting source file attribute for root feature...");
                TraVarTUtils.addAttribute(root, "sourceFile", model.getSourceFile());
            }
            if (Objects.nonNull(model.getFactoryId())) {
                LOGGER.log(Level.DEBUG, "Setting factory ID attribute for root feature...");
                TraVarTUtils.addAttribute(root, "factoryId", model.getFactoryId());
            }
        }
        if (Objects.nonNull(model.getMainMenu())) {
            TraVarTUtils.addAttribute(root, MAIN_MENU_ATTRIBUTE, KconfigPrompts.toUvlText(model.getMainMenu()));
        }
        TraVarTUtils.setAbstract(root, true);
        TraVarTUtils.addFeature(fm, root);
        TraVarTUtils.setRoot(fm, root);
        // Process the internal nodes
        // Add them directly to the root of the feature model
        for (KconfigNode node : original.nodes().values()) {
            processNode(node, fm, KconfigModules.isAllowed(graph), isRoundTrip);
        }

        // TODO Refactor to make process* methods to directly add the generated constraints instead of returning them
        if (graph.dependencies().containsKey(null)) {
            throw new IllegalStateException("There are conditions without a symbol: "
                    + graph.dependencies().get(null));
        }
        // In the order of the file, so that the features also have this order
        Set<KconfigNode> sourceNodes = new LinkedHashSet<>(graph.nodes().values());
        sourceNodes.addAll(graph.dependencies().keySet());
        for (KconfigNode sourceNode : sourceNodes) {
            if (graph.dependencies().get(sourceNode).isEmpty()) {
                continue;
            }
            if (KconfigContainerRules.isDecidedByConditions(sourceNode)) {
                KconfigContainerRules.moveBelowDependency(sourceNode, graph, fm);
                continue;
            }
            for (Pair<Formula, Boolean> dependency : graph.dependencies().get(sourceNode)) {
                // Model as implication if dependency expression composite or `select` switch active
                // Last term in or predicate is to check if any negated literals occur
                if (dependency.getRight()
                        || !dependency.getLeft().isAtomicFormula()
                        || !dependency.getLeft().literals().stream().allMatch(Literal::phase)
                        || dependency.getLeft() instanceof Variable v
                                && (KconfigComparison.of(v).isPresent()
                                        || graph.nodes().get(v.name()) instanceof KconfigModuleNode)) {
                    Formula fImpl = ffactory.implication(
                            ffactory.variable(sourceNode.getName()), ffactory.importFormula(dependency.getLeft()));
                    Constraint impl = null;
                    try {
                        // Might fail if formula is in subset of LogicNG not supported by UVL?
                        impl = KconfigNumbersAndTexts.toConstraint(fImpl);
                        TraVarTUtils.addOwnConstraint(fm, impl);
                    } catch (Exception e) {
                        LOGGER.error(
                                "The condition {} of {} cannot be written in UVL",
                                dependency.getLeft(),
                                sourceNode.getName());
                        throw e;
                    }
                    if (isRoundTrip && dependency.getRight()) {
                        // FIXME Probably breaks for nodes with multiple select dependencies
                        TraVarTUtils.addAttribute(
                                TraVarTUtils.getFeature(fm, sourceNode.getName()),
                                SELECT_MARKER,
                                fm.getOwnConstraints().indexOf(impl));
                    }
                } else if (dependency.getLeft().isConstantFormula()) {
                    // dependency to `true` should not occur -> this if-block should only match for `depends on false`
                    assert !dependency.getLeft().evaluate(null);
                    TraVarTUtils.setHidden(TraVarTUtils.getFeature(fm, sourceNode.getName()), true);
                } else {
                    Collection<KconfigNode> targetNodes = TreeProcessor.extractNodes(dependency.getLeft(), graph);
                    if (targetNodes.size() != 1) {
                        // Without the error, the condition would be lost
                        throw new IllegalStateException(
                                "The condition " + dependency.getLeft() + " of " + sourceNode.getName()
                                        + " cannot be transformed, because there is no such symbol in the model");
                    }
                    TraVarTUtils.addOwnConstraints(
                            fm, processRule(sourceNode, targetNodes.iterator().next(), fm));
                }
            }
        }
        KconfigContainerRules.addTo(fm, graph);
        if (isRoundTrip) {
            KconfigUndefinedSymbols.addTo(fm, model.getInnerGraph());
            KconfigModules.storeConditions(fm, original);
            original.nodes()
                    .values()
                    .forEach(n -> KconfigIfBlocks.addToFeature(n, TraVarTUtils.getFeature(fm, n.getName())));
            graph.nodes().values().stream()
                    .filter(n -> n instanceof KconfigChoice choice && choice.isNamed())
                    .forEach(n ->
                            TraVarTUtils.addAttribute(TraVarTUtils.getFeature(fm, n.getName()), NAMED_ATTRIBUTE, true));
        }
        KconfigModules.addTo(fm, graph, original);
        if (isRoundTrip) {
            return KconfigStructure.restore(fm, model.getInnerGraph());
        }
        return fm;
    }

    /** Whether the model was transformed from Kconfig, and not written in UVL. */
    static boolean isFromKconfig(FeatureModel model) {
        return isAddedRoot(model.getRootFeature());
    }

    /** Whether the feature is the root that was added on the way to UVL. It is not in the Kconfig file. */
    private static boolean isAddedRoot(Feature feature) {
        if (feature.getParentGroup() != null) {
            return false;
        }
        return ROOT_NODE_NAME.equals(feature.getFeatureName())
                || OLD_ROOT_NODE_NAME.equals(feature.getFeatureName())
                        && TraVarTUtils.getAttributeValue(feature, MODEL_NAME_ATTRIBUTE) != null;
    }

    /**
     * Convert given config symbol (represented by a KConfigNode object) to a
     * feature (or multiple features). The transformation is applied based on the
     * type of the config symbol.
     *
     * @param node    the KConfigNode instance to process, represents a config
     *                symbol
     */
    private static void processNode(KconfigNode node, FeatureModel root, boolean isModuleAllowed, boolean isRoundTrip) {
        CoreModelFactory factory = CoreModelFactory.getInstance();
        if (TraVarTUtils.getFeature(root, node.getName()) != null) {
            // This node was already processed (probably enclosing choice block)
            return;
        }
        Feature feature = factory.createFeature(node.getName());
        KconfigPrompts.addToFeature(node, feature);
        KconfigDefaults.addToFeature(node, feature);
        KconfigNumbersAndTexts.addToFeature(node, feature);
        if (!TraVarTUtils.hasRoot(root)) {
            return;
        }
        // Rule 1: A boolean config symbol corresponds to a feature (A eqv. A)
        // Special cases for menus and tristate symbols
        if (node instanceof KconfigMenuNode || node instanceof KconfigBooleanChoice) {
            // No ambiguity here: Abstract feature with optional group -> menu
            TraVarTUtils.setAbstract(feature, true);
        }
        if (isRoundTrip && (node instanceof KconfigTristateNode || node instanceof KconfigTristateChoice)) {
            // Only stores the type, KconfigModules adds a feature for the value m
            TraVarTUtils.addAttribute(feature, TRISTATE_ATTRIBUTE_NAME, false);
        }
        if (node instanceof KconfigBooleanNode symbol && symbol.getModulesOption() != null) {
            TraVarTUtils.addAttribute(feature, KconfigModules.OPTION_ATTRIBUTE, symbol.getModulesOption());
        }
        if (isRoundTrip && isModuleAllowed && node instanceof KconfigTristateChoice choice) {
            // The group does not show this, because all symbols can be n
            TraVarTUtils.addAttribute(feature, OPTIONAL_ATTRIBUTE, choice.isOptional());
        }
        if (node.getEnclosingNode() != null) {
            Feature immediateParent;
            while (true) {
                immediateParent =
                        TraVarTUtils.getFeature(root, node.getEnclosingNode().getName());
                if (immediateParent != null) {
                    break;
                }
                processNode(node.getEnclosingNode(), root, isModuleAllowed, isRoundTrip);
            }
            if (node.getEnclosingNode() instanceof KconfigChoice choice) {
                addToChoice(feature, choice, immediateParent, root, isModuleAllowed);
            } else {
                TraVarTUtils.addToGroup(root, feature, immediateParent, GroupType.OPTIONAL, 0);
            }
            return;
        }
        // If there is no enclosing node, make new feature direct child of root
        TraVarTUtils.addToGroup(root, feature, root.getRootFeature(), GroupType.OPTIONAL, 0);
        // TODO Allow multiple groups of the same type (make method UVL-conform)
    }

    private static void addToChoice(
            Feature symbol, KconfigChoice choice, Feature choiceFeature, FeatureModel fm, boolean isModuleAllowed) {
        if (choiceFeature.getChildren().isEmpty()) {
            choiceFeature.addChildren(KconfigChoiceGroups.create(choice, isModuleAllowed));
        }
        choiceFeature.getChildren().getFirst().getFeatures().add(symbol);
        symbol.setParentGroup(choiceFeature.getChildren().getFirst());
        TraVarTUtils.addFeature(fm, choiceFeature);
    }

    /**
     * Process a dependency between the config symbols `source` and `target`. This
     * method only processes one-to-one dependencies, dependencies with composite
     * target expression should be handled in processGraph.
     *
     * This method manipulates the structure of the feature model `fm`. Some
     * dependencies cannot be transformed merely through structural changes. If
     * cross-tree constraints are required to transform a dependency, this method
     * will output cross-tree constraints (possibly multiple of them, hence the
     * Collection output). These Constraint instances should be added to the
     * respective ConstraintsType instance by the caller.
     *
     * @param source The left-hand side of the dependency (depender)
     * @param target The right-hand side of the dependency (dependee)
     * @param fm     Underlying feature model
     * @return List containing Constraint instances representing cross-tree
     *         constraints to be added to the respective feature model
     */
    private static Collection<Constraint> processRule(KconfigNode source, KconfigNode target, FeatureModel fm) {
        CoreModelFactory factory = CoreModelFactory.getInstance();
        Feature sourceFeature = TraVarTUtils.getFeature(fm, source.getName());
        Feature targetFeature = TraVarTUtils.getFeature(fm, target.getName());
        if (Objects.isNull(targetFeature) || Objects.isNull(sourceFeature)) {
            // Without the error, the condition would be lost
            throw new IllegalStateException("The condition " + target.getName() + " of " + source.getName()
                    + " cannot be transformed, because one of them has no feature");
        }
        if (source instanceof KconfigTristateNode || source instanceof KconfigTristateChoice) {
            // TODO Do not ignore menuconfig nodes
            if (target instanceof KconfigBooleanNode
                    || target instanceof KconfigBooleanChoice
                    || target instanceof KconfigUnknownNode) {
                // Boolean configuration symbols do not affect the "active" attribute, process dependency as if it's a
                // boolean-to-boolean dependency
                if (!KconfigContainerRules.canBeMoved(source, sourceFeature, targetFeature, fm)
                        || !(target instanceof KconfigBooleanNode)) {
                    // No structural changes
                    // Additionally, avoid structural processing of dependencies on choice blocks
                    Constraint dependencyRuleExpression = factory.createImplicationConstraint(
                            factory.createLiteralConstraint(sourceFeature.getFeatureName()),
                            factory.createLiteralConstraint(targetFeature.getFeatureName()));
                    return List.of(dependencyRuleExpression);
                }
                KconfigContainerRules.move(sourceFeature, targetFeature, GroupType.OPTIONAL, fm);
                // Emit no cross-tree constraints
                return List.of();
            }
            if (target instanceof KconfigTristateNode || target instanceof KconfigTristateChoice) {
                // KconfigModules adds the constraint for the values m and y
                return List.of(factory.createImplicationConstraint(
                        factory.createLiteralConstraint(sourceFeature.getFeatureName()),
                        factory.createLiteralConstraint(targetFeature.getFeatureName())));
            }
            if (target instanceof KconfigMenuNode) {
                // Menus cannot occur as dependency targets
                throw new UnsupportedOperationException(
                        "Cannot process constaint: Constaint has menu node on right-hand side");
            }
            throw new UnsupportedOperationException(
                    "Cannot process constraint: Unknown node type (right-hand side), check " + target.getName());
        }
        if (!(source instanceof KconfigBooleanNode)
                && !(source instanceof KconfigBooleanChoice)
                && !(source instanceof KconfigMenuNode)) {
            throw new UnsupportedOperationException(
                    "Cannot process constraint: Unknown node type (left-hand side), check " + source.getName());
        }
        // return null;
        if (target instanceof KconfigBooleanNode
                || target instanceof KconfigUnknownNode) { // TODO Do not ignore menuconfig nodes
            // An undefined symbol is never there, so nothing is moved below it
            if (target instanceof KconfigBooleanNode
                    && KconfigContainerRules.canBeMoved(source, sourceFeature, targetFeature, fm)) {
                KconfigContainerRules.move(sourceFeature, targetFeature, GroupType.OPTIONAL, fm);
                // Emit no cross-tree constraints
                return List.of();
            }
            Constraint dependencyRuleExpression = factory.createImplicationConstraint(
                    factory.createLiteralConstraint(sourceFeature.getFeatureName()),
                    factory.createLiteralConstraint(targetFeature.getFeatureName()));
            return List.of(dependencyRuleExpression);
        }
        if (target instanceof KconfigChoice
                || target instanceof KconfigTristateNode
                || target instanceof KconfigTristateChoice) {
            Constraint dependencyRuleExpression = factory.createImplicationConstraint(
                    factory.createLiteralConstraint(sourceFeature.getFeatureName()),
                    factory.createLiteralConstraint(targetFeature.getFeatureName()));
            return List.of(dependencyRuleExpression);
        }
        if (target instanceof KconfigMenuNode) {
            // Menus cannot occur as dependency targets
            throw new UnsupportedOperationException(
                    "Cannot process constaint: Constaint has menu node on right-hand side");
        } else {
            throw new UnsupportedOperationException(
                    "Cannot process constraint: Unknown node type (right-hand side), check " + target.getName());
        }
    }

    /** @param nameReplacement replaces every character of a name that is not allowed in Kconfig */
    public static KconfigModel processToGraph(FeatureModel withModules, String nameReplacement)
            throws NotSupportedVariabilityTypeException {
        KconfigChoiceGroups.warnAboutCopies(withModules.getRootFeature());
        FeatureModel model = KconfigModules.removeFrom(withModules, SELECT_MARKER);
        FormulaFactory f = KconfigExpressions.createFactory();
        Feature root = model.getRootFeature();
        String factoryId = (String) TraVarTUtils.getAttributeValue(root, "factoryId");
        String modelName = (String) TraVarTUtils.getAttributeValue(root, MODEL_NAME_ATTRIBUTE);
        // Use self as factory if original factory unknown
        factoryId =
                Objects.nonNull(factoryId) ? factoryId : KconfigModelTwoWayGraphTransformer.class.getCanonicalName();
        modelName = Objects.nonNull(modelName) ? modelName : "Kconfig";
        KconfigModelImpl kmodel = new KconfigModelImpl(factoryId, modelName);
        kmodel.setSourceFile((String) TraVarTUtils.getAttributeValue(root, "sourceFile"));
        kmodel.setMainMenu((String) TraVarTUtils.getAttributeValue(root, MAIN_MENU_ATTRIBUTE));
        processFeature(root, null, kmodel.getInnerGraph());
        Set<Constraint> promptConstraints = KconfigPromptConditions.findConstraints(model, kmodel.getInnerGraph(), f);
        for (ImplicationConstraint ccc : KconfigNumbersAndTexts.withoutValues(model, kmodel.getInnerGraph()).stream()
                .filter(c -> !promptConstraints.contains(c))
                .filter(ImplicationConstraint.class::isInstance)
                .map(ImplicationConstraint.class::cast)
                .collect(Collectors.toList())) {
            // By filtering non-implications, we also ignore the constraints that added by, e.g., tristate choices
            Formula sourceExp = KconfigNumbersAndTexts.toFormula(ccc.getLeft(), kmodel.getInnerGraph(), f);
            Formula targetExp = KconfigNumbersAndTexts.toFormula(ccc.getRight(), kmodel.getInnerGraph(), f);
            var sourceNodes = TreeProcessor.extractNodes(sourceExp, kmodel.getInnerGraph());
            if (sourceNodes.isEmpty()) {
                continue; // Probably an implication with attributes, ignore it
            }
            if (sourceNodes.size() > 1) {
                // FIXME Use detection over NNFs as used in one-way transformation
                throw new IllegalStateException("Model contains constraint with composite left-side, not supported!");
            }
            // Is the currently processed implication marked as a select dependency? Compare attributes
            // The marker is an Integer, or a Long if the model was read from a file
            Number selectMarker = (Number) ObjectUtils.defaultIfNull(
                    TraVarTUtils.getAttributeValue(
                            TraVarTUtils.getFeature(
                                    model, sourceNodes.getFirst().getName()),
                            SELECT_MARKER),
                    -99);
            kmodel.getInnerGraph()
                    .dependencies()
                    .put(
                            sourceNodes.getFirst(),
                            MutablePair.of(
                                    targetExp,
                                    selectMarker.intValue()
                                            == model.getOwnConstraints().indexOf(ccc)));
        }
        KconfigModules.restoreConditions(
                model, kmodel.getInnerGraph(), n -> !KconfigContainerRules.isDecidedByConditions(n), f);
        KconfigContainerRules.readFrom(model, kmodel.getInnerGraph(), f);
        KconfigUndefinedSymbols.readSelects(model, kmodel.getInnerGraph(), f);
        KconfigModules.restoreConditions(
                model, kmodel.getInnerGraph(), KconfigContainerRules::isDecidedByConditions, f);
        nameChoicesInConditions(kmodel.getInnerGraph());
        new KconfigNames(kmodel.getInnerGraph(), nameReplacement).rename(kmodel.getInnerGraph());
        // Finalize model
        kmodel.getInnerGraph().nodes().values().forEach(KconfigNode::close);
        return kmodel;
    }

    /** Another element can only depend on a choice that has a name in Kconfig. */
    private static void nameChoicesInConditions(KconfigGraph graph) {
        graph.dependencies().keySet().stream()
                .flatMap(n -> graph.dependencies().get(n).stream())
                .flatMap(d -> TreeProcessor.extractNodes(d.getLeft(), graph).stream())
                .filter(KconfigChoice.class::isInstance)
                .map(KconfigChoice.class::cast)
                .forEach(c -> c.setNamed(true));
    }

    private static KconfigChoice createChoice(Feature feature, Group group, KconfigMenuNode enclosing)
            throws NotSupportedVariabilityTypeException {
        String name = feature.getFeatureName();
        if (feature.getChildren().size() > 1) {
            throw new NotSupportedVariabilityTypeException(
                    "The round trip to Kconfig does not support several groups below " + name
                            + ", because a choice contains only one group");
        }
        boolean isAtMostOne = group.GROUPTYPE == GroupType.ALTERNATIVE || KconfigChoiceGroups.isAtMostOne(group);
        if (group.GROUPTYPE == GroupType.GROUP_CARDINALITY && !isAtMostOne && !KconfigChoiceGroups.isAnyNumber(group)) {
            throw new NotSupportedVariabilityTypeException("The round trip to Kconfig does not support the cardinality "
                    + group.getCardinality() + " of the group of " + name);
        }
        boolean isMarked = TraVarTUtils.containsAttribute(feature, TRISTATE_ATTRIBUTE_NAME);
        if (!isAtMostOne
                && !isMarked
                && group.getFeatures().stream()
                        .noneMatch(m -> TraVarTUtils.containsAttribute(m, TRISTATE_ATTRIBUTE_NAME))) {
            // Only one bool symbol of a choice can be selected
            throw new NotSupportedVariabilityTypeException("The round trip to Kconfig does not support the or group of "
                    + name + ", because none of its features is tristate");
        }
        KconfigChoice choice = isAtMostOne && !isMarked
                ? new KconfigBooleanChoice(name, enclosing)
                : new KconfigTristateChoice(name, enclosing);
        choice.setOptional(group.GROUPTYPE == GroupType.GROUP_CARDINALITY
                && !Boolean.FALSE.equals(TraVarTUtils.getAttributeValue(feature, OPTIONAL_ATTRIBUTE)));
        choice.setNamed(Boolean.TRUE.equals(TraVarTUtils.getAttributeValue(feature, NAMED_ATTRIBUTE)));
        return choice;
    }

    /**
     * A choice of Kconfig contains only symbols. A feature with an own alternative
     * or or group would become a choice itself, an abstract feature a menu.
     */
    private static KconfigNode processChoiceMember(Feature member, KconfigChoice choice, KconfigGraph graph)
            throws NotSupportedVariabilityTypeException {
        KconfigNode node = processFeature(member, choice, graph);
        if (!KconfigValueNode.canBeSelected(node)) {
            throw new NotSupportedVariabilityTypeException(
                    "The round trip to Kconfig does not support the groups below " + member.getFeatureName()
                            + ", because " + choice.getName() + " is a choice and can only contain symbols");
        }
        return node;
    }

    // TODO Support feature models with multi-group features
    private static KconfigNode processFeature(Feature current, KconfigMenuNode enclosing, KconfigGraph graph)
            throws NotSupportedVariabilityTypeException {
        FormulaFactory f = KconfigExpressions.createFactory();
        KconfigNode node = null;
        if (isAddedRoot(current)) {
            for (Group group : current.getChildren()) {
                for (Feature feat : group.getFeatures()) {
                    processFeature(feat, null, graph);
                }
            }
            return null;
        }
        Group choiceGroup = current.getChildren().stream()
                .filter(g -> CHOICE_GROUPS.contains(g.GROUPTYPE))
                .findFirst()
                .orElse(null);
        if (choiceGroup != null) {
            KconfigChoice choice = createChoice(current, choiceGroup, enclosing);
            for (Feature feat : choiceGroup.getFeatures()) {
                choice.addContent(processChoiceMember(feat, choice, graph));
            }
            node = choice;
        } else if (TraVarTUtils.isAbstract(current)) {
            KconfigMenuNode menu = new KconfigMenuNode(current.getFeatureName(), enclosing);
            for (Group group : current.getChildren()) {
                for (Feature feat : group.getFeatures()) {
                    menu.addContent(processFeature(feat, menu, graph));
                }
            }
            if (TraVarTUtils.containsAttribute(current, KconfigPrompts.PROMPT_ATTRIBUTE)) {
                menu.setPrompt(KconfigPrompts.fromFeature(current));
            }
            menu.setVisibleIf(KconfigPrompts.visibleIfFromFeature(current));
            node = menu;
        } else {
            node = KconfigUndefinedSymbols.isUndefined(current)
                    ? new KconfigUnknownNode(current.getFeatureName())
                    : KconfigNumbersAndTexts.createNode(current, enclosing)
                            .orElseGet(() -> TraVarTUtils.containsAttribute(current, TRISTATE_ATTRIBUTE_NAME)
                                    ? new KconfigTristateNode(current.getFeatureName(), enclosing)
                                    : new KconfigBooleanNode(current.getFeatureName(), enclosing));
            // Symbols are in the optional group, choices and menus in the mandatory group
            for (Group group : current.getChildren()) {
                for (Feature feat : group.getFeatures()) {
                    // Add B -> A forward dependency for each group member. It is not part of the menu or
                    // choice of the current symbol: only nodes outside of them are moved below a symbol.
                    graph.dependencies()
                            .put(processFeature(feat, null, graph), MutablePair.of(f.variable(node.getName()), false));
                }
            }
        }
        KconfigIfBlocks.addToNode(current, node);
        if (KconfigPrompts.canHavePrompt(node)) {
            KconfigPrompts.addToNode(current, node);
            node.setDefaults(KconfigDefaults.fromFeature(current));
            node.setImplied(KconfigDefaults.impliedFromFeature(current));
            if (node instanceof KconfigBooleanNode symbol
                    && TraVarTUtils.getAttributeValue(current, KconfigModules.OPTION_ATTRIBUTE)
                            instanceof String option) {
                symbol.setModulesOption(option);
            }
        }
        // Hidden only because of a missing prompt? Otherwise it had `depends on $false`
        boolean promptMissing = KconfigPrompts.canHavePrompt(node) && node.getPrompt() == null;
        if (TraVarTUtils.isHidden(current) && !promptMissing) {
            graph.dependencies().put(node, MutablePair.of(f.falsum(), false));
        }
        // The if block above should initialize `node` in all cases
        // If `current` was root, this code isn't reachable
        assert Objects.nonNull(node);
        graph.nodes().put(current.getFeatureName(), node);
        return node;
    }
}
