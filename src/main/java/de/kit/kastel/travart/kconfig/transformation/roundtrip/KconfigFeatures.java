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
package de.kit.kastel.travart.kconfig.transformation.roundtrip;

import at.jku.cps.travart.core.helpers.TraVarTUtils;
import at.jku.cps.travart.core.helpers.UVLTexts;
import de.kit.kastel.travart.kconfig.model.KconfigGraph;
import de.kit.kastel.travart.kconfig.model.KconfigMetadata;
import de.kit.kastel.travart.kconfig.model.KconfigMetadata.Kind;
import de.kit.kastel.travart.kconfig.model.KconfigNode;
import de.kit.kastel.travart.kconfig.model.nodes.choice.KconfigChoice;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigIntNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigStringNode;
import de.kit.kastel.travart.kconfig.transformation.KconfigDefaults;
import de.kit.kastel.travart.kconfig.transformation.KconfigNames;
import de.kit.kastel.travart.kconfig.transformation.KconfigNumbersAndTexts;
import de.kit.kastel.travart.kconfig.transformation.KconfigPrompts;
import de.vill.model.Attribute;
import de.vill.model.Feature;
import de.vill.model.FeatureModel;
import de.vill.model.FeatureType;
import de.vill.model.Group;
import de.vill.model.Group.GroupType;
import de.vill.model.constraint.Constraint;
import de.vill.model.constraint.ExpressionConstraint;
import de.vill.model.constraint.LiteralConstraint;
import de.vill.model.expression.Expression;
import de.vill.model.expression.LiteralExpression;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

/**
 * Restores the names, types, cardinalities and attributes of features that Kconfig
 * cannot store. A number or text that has two symbols becomes one feature again.
 */
final class KconfigFeatures {

    private static final Logger LOGGER = LogManager.getLogger();

    /** These attributes contain names of symbols. */
    private static final Set<String> TEXTS_WITH_NAMES = Set.of(
            KconfigDefaults.DEFAULT_ATTRIBUTE,
            KconfigPrompts.CONDITION_ATTRIBUTE,
            KconfigNumbersAndTexts.RANGE_ATTRIBUTE);

    private static final Pattern WORD = Pattern.compile("\\W+");

    private final FeatureModel model;
    private final Map<String, Feature> features;
    private final KconfigGraph graph;
    /** The new feature for the name of a symbol. */
    private final Map<String, Feature> changed = new LinkedHashMap<>();

    private final Map<Feature, String> names = new LinkedHashMap<>();

    /** @param features the features for the names of the symbols */
    KconfigFeatures(FeatureModel model, Map<String, Feature> features, KconfigGraph graph) {
        this.model = model;
        this.features = features;
        this.graph = graph;
    }

    void restore(List<KconfigNode> nodes) {
        Map<String, KconfigNode> values = new HashMap<>();
        Map<KconfigNode, String> texts = new LinkedHashMap<>();
        for (KconfigNode node : nodes) {
            for (KconfigMetadata metadata : node.getMetadata()) {
                if (metadata.kind() == Kind.VALUE) {
                    values.put(metadata.feature(), node);
                } else if (metadata.kind() == Kind.FEATURE) {
                    texts.put(node, metadata.feature());
                }
            }
        }
        Map<String, Feature> originals = UVLTexts.readFeatures(texts.values());
        // When a symbol was copied by hand, both have the same name
        Map<String, Long> uses = texts.values().stream()
                .map(originals::get)
                .filter(Objects::nonNull)
                .collect(Collectors.groupingBy(Feature::getFeatureName, Collectors.counting()));
        texts.forEach((node, text) -> {
            Feature original = originals.get(text);
            if (original != null
                    && (uses.get(original.getFeatureName()) > 1
                            || !restore(node, values.get(node.getName()), original))) {
                LOGGER.warn(
                        "The metadata \"feature {}\" does not fit to the symbol {}, it is ignored",
                        text,
                        node.getName());
            }
        });
        if (!changed.isEmpty()) {
            removeOldNames();
            model.getConstraints().forEach(this::replaceReferences);
            names.keySet().forEach(f -> model.getFeatureMap().remove(f.getFeatureName()));
            names.forEach(Feature::setFeatureName);
            names.keySet().forEach(f -> model.getFeatureMap().put(f.getFeatureName(), f));
        }
    }

    private boolean restore(KconfigNode node, KconfigNode valueNode, Feature original) {
        Feature feature = features.get(node.getName());
        Feature value = valueNode == null ? null : features.get(valueNode.getName());
        String name = original.getFeatureName();
        if (feature == null
                || !KconfigNames.isNameOf(node.getName(), name)
                || valueNode != null
                        && (!isOnlyValue(value, feature) || !KconfigNames.isNameOf(valueNode.getName(), name))) {
            return false;
        }
        KconfigNode withValue = valueNode == null ? node : valueNode;
        boolean isNameFree =
                !features.containsKey(name) || features.get(name) == feature || features.get(name) == value;
        if (!isNameFree || !hasSameType(original, withValue)) {
            return false;
        }
        restoreAttributes(feature, value == null ? feature : value, original, withValue);
        feature.setFeatureType(original.getFeatureType());
        feature.setCardinality(original.getCardinality());
        if (value != null) {
            removeValue(feature, value);
            changed.put(valueNode.getName(), feature);
        }
        if (value != null || !node.getName().equals(name)) {
            changed.put(node.getName(), feature);
            names.put(feature, name);
        }
        return true;
    }

    private static boolean isOnlyValue(Feature value, Feature feature) {
        return value != null
                && value.getParentFeature() == feature
                && value.getParentGroup().GROUPTYPE == GroupType.MANDATORY
                && value.getChildren().isEmpty();
    }

    /** Kconfig has no Real features, they are bool symbols. */
    private static boolean hasSameType(Feature original, KconfigNode node) {
        FeatureType type = original.getFeatureType();
        return node instanceof KconfigIntNode
                ? type == FeatureType.INT
                : node instanceof KconfigStringNode
                        ? type == FeatureType.STRING
                        : type != FeatureType.INT && type != FeatureType.STRING;
    }

    /** The attributes are the original ones, except for those that were changed in Kconfig. */
    private void restoreAttributes(Feature feature, Feature value, Feature original, KconfigNode node) {
        Map<String, Attribute<?>> result = new LinkedHashMap<>();
        original.getAttributes().forEach((key, a) -> result.put(key, new Attribute<>(key, a.getValue(), feature)));
        Object text = TraVarTUtils.getAttributeValue(original, KconfigPrompts.PROMPT_ATTRIBUTE);
        if (node.getPrompt() != null
                && !node.getPrompt().equals(text == null ? original.getFeatureName() : text.toString())) {
            result.put(
                    KconfigPrompts.PROMPT_ATTRIBUTE,
                    new Attribute<>(
                            KconfigPrompts.PROMPT_ATTRIBUTE, KconfigPrompts.toUvlText(node.getPrompt()), feature));
        }
        Set<String> defaults = Set.copyOf(KconfigDefaults.fromFeature(value));
        List<String> originalDefaults = KconfigDefaults.fromFeature(original);
        if (node instanceof KconfigStringNode) {
            originalDefaults = KconfigDefaults.quote(originalDefaults, features.keySet());
        }
        if (canCompareDefaults(original, node) && !defaults.equals(withoutZero(originalDefaults, node))) {
            result.remove(KconfigDefaults.DEFAULT_ATTRIBUTE);
            if (!defaults.isEmpty()) {
                result.put(
                        KconfigDefaults.DEFAULT_ATTRIBUTE,
                        new Attribute<>(
                                KconfigDefaults.DEFAULT_ATTRIBUTE,
                                TraVarTUtils.getAttributeValue(value, KconfigDefaults.DEFAULT_ATTRIBUTE),
                                feature));
            }
        }
        feature.getAttributes().clear();
        feature.getAttributes().putAll(result);
    }

    /**
     * Without a condition, constraints never change the default values. Real features
     * and symbols of a choice have no default value in Kconfig.
     */
    private static boolean canCompareDefaults(Feature original, KconfigNode node) {
        return original.getFeatureType() != FeatureType.REAL
                && !(node.getEnclosingNode() instanceof KconfigChoice)
                && node.getPrompt() != null
                && node.getPromptCondition() == null;
    }

    /** Every number gets <code>default 0</code> at the end if it has no value for all cases. */
    private static Set<String> withoutZero(List<String> defaults, KconfigNode node) {
        List<String> result = new ArrayList<>(defaults);
        if (node instanceof KconfigIntNode) {
            if (result.isEmpty() || result.getLast().contains(" if ")) {
                result.add(
                        node.getDefaults().isEmpty() ? "0" : node.getDefaults().getLast());
            }
            if (result.size() == 1 && Set.of("0", "0x0").contains(result.getFirst())) {
                return Set.of();
            }
        }
        return Set.copyOf(result);
    }

    private void removeValue(Feature feature, Feature value) {
        Group group = value.getParentGroup();
        group.getFeatures().removeIf(f -> f == value);
        feature.getChildren().removeIf(g -> g.getFeatures().isEmpty());
        model.getFeatureMap().remove(value.getFeatureName());
    }

    /**
     * The conditions of a prompt or default value contain the names of symbols, which
     * can be different now. The constraints say the same, so nothing is lost.
     */
    private void removeOldNames() {
        for (Feature feature :
                TraVarTUtils.getFeatureMapFromRoot(model.getRootFeature()).values()) {
            feature.getAttributes()
                    .entrySet()
                    .removeIf(e -> TEXTS_WITH_NAMES.contains(e.getKey())
                            && e.getValue().getValue() instanceof String text
                            && Stream.of(WORD.split(text))
                                    .anyMatch(w -> changed.containsKey(w) && !w.equals(names.get(changed.get(w)))));
        }
    }

    private void replaceReferences(Constraint constraint) {
        if (constraint instanceof LiteralConstraint literal
                && changed.containsKey(literal.getReference().getIdentifier())) {
            literal.setReference(changed.get(literal.getReference().getIdentifier()));
        } else if (constraint instanceof ExpressionConstraint expression) {
            expression.getExpressionSubParts().forEach(this::replaceReferences);
        }
        constraint.getConstraintSubParts().forEach(this::replaceReferences);
    }

    private void replaceReferences(Expression expression) {
        if (expression instanceof LiteralExpression literal
                && literal.getContent() != null
                && changed.containsKey(literal.getContent().getIdentifier())) {
            literal.setContent(changed.get(literal.getContent().getIdentifier()));
        }
        expression.getExpressionSubParts().forEach(this::replaceReferences);
    }
}
