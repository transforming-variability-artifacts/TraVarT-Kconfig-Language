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
package de.kit.kastel.travart.kconfig.transformation;

import at.jku.cps.travart.core.transformation.DefaultModelTransformationProperties;
import de.kit.kastel.travart.kconfig.model.KconfigNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigHexNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigIntNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigStringNode;
import de.vill.model.Attribute;
import de.vill.model.Cardinality;
import de.vill.model.Feature;
import de.vill.model.FeatureType;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.apache.commons.collections4.ListUtils;

/**
 * Decides whether the metadata of a Kconfig file needs a feature as text, because
 * Kconfig cannot store everything.
 */
public final class KconfigFeatureText {

    /** The constraints at a feature are written like all others. */
    private static final Set<String> CONSTRAINTS = Set.of("constraint", "constraints");

    private KconfigFeatureText() {}

    /**
     * Whether the way back creates the same feature without any metadata.
     *
     * @param node     the symbol with the prompt and the value
     * @param defaults the default values of the choices below the feature
     */
    public static boolean isRestored(final Feature feature, final KconfigNode node, final List<String> defaults) {
        Cardinality cardinality = feature.getCardinality();
        return feature.getFeatureName().equals(node.getName())
                && feature.getFeatureType() == typeOf(node)
                && (cardinality == null || cardinality.equals(Cardinality.getStandardFeatureCardinality()))
                && toText(feature).equals(restoredAttributes(node, defaults));
    }

    /** Returns null for a bool symbol, because most features have no type. */
    public static FeatureType typeOf(final KconfigNode node) {
        return node instanceof KconfigIntNode
                ? FeatureType.INT
                : node instanceof KconfigStringNode ? FeatureType.STRING : null;
    }

    private static Map<String, String> toText(Feature feature) {
        return feature.getAttributes().entrySet().stream()
                .filter(e -> !CONSTRAINTS.contains(e.getKey()))
                .collect(Collectors.toMap(Map.Entry::getKey, e -> e.getValue().toString(true, "")));
    }

    private static Map<String, String> restoredAttributes(KconfigNode node, List<String> defaultsOfChoices) {
        Feature result = new Feature(node.getName());
        KconfigPrompts.addToFeature(node, result);
        KconfigDefaults.addToFeature(node, result);
        KconfigNumbersAndTexts.addToFeature(node, result);
        removeGenerated(result, node);
        List<String> defaults = ListUtils.union(KconfigDefaults.fromFeature(result), defaultsOfChoices);
        if (!defaults.isEmpty()) {
            result.getAttributes()
                    .put(
                            KconfigDefaults.DEFAULT_ATTRIBUTE,
                            new Attribute<>(
                                    KconfigDefaults.DEFAULT_ATTRIBUTE,
                                    String.join(KconfigDefaults.SEPARATOR, defaults),
                                    result));
        }
        return toText(result);
    }

    /**
     * Removes the attributes that only contain what the transformation from UVL
     * writes for every feature: a prompt with the name, <code>default y</code> for a
     * feature that the user cannot choose, <code>hidden</code> for a feature that can
     * never be selected, and <code>default 0</code> for a number.
     */
    public static void removeGenerated(final Feature feature, final KconfigNode node) {
        Map<String, Attribute<?>> attributes = new LinkedHashMap<>(feature.getAttributes());
        if (feature.getFeatureName().equals(node.getPrompt())) {
            attributes.remove(KconfigPrompts.PROMPT_ATTRIBUTE);
        }
        if (typeOf(node) == null
                && node.getPrompt() == null
                && node.getDefaults().equals(List.of("y"))) {
            attributes.remove(KconfigDefaults.DEFAULT_ATTRIBUTE);
            attributes.remove(DefaultModelTransformationProperties.HIDDEN_ATTRIBUTE);
        }
        if (node.getPrompt() != null) {
            // The feature can never be selected, and there is a constraint for this
            attributes.remove(DefaultModelTransformationProperties.HIDDEN_ATTRIBUTE);
        }
        if (node instanceof KconfigIntNode
                && node.getDefaults().equals(List.of(node instanceof KconfigHexNode ? "0x0" : "0"))) {
            attributes.remove(KconfigDefaults.DEFAULT_ATTRIBUTE);
        }
        feature.getAttributes().clear();
        feature.getAttributes().putAll(attributes);
    }
}
