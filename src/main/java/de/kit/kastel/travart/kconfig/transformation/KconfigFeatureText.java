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

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.commons.collections4.ListUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import at.jku.cps.travart.core.transformation.DefaultModelTransformationProperties;
import de.kit.kastel.travart.kconfig.model.KconfigNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigHexNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigIntNode;
import de.kit.kastel.travart.kconfig.model.nodes.value.KconfigStringNode;
import de.vill.main.UVLModelFactory;
import de.vill.model.Attribute;
import de.vill.model.Cardinality;
import de.vill.model.Feature;
import de.vill.model.FeatureType;

/**
 * Writes a feature in one line, as in UVL but without the features below it, for
 * example <code>Real Weight {cost 80}</code>. The metadata of a Kconfig file
 * contains it if Kconfig cannot store everything.
 */
public final class KconfigFeatureText {

	private static final Logger LOGGER = LogManager.getLogger();

	private static final String PLACEHOLDER = "F";
	/** The UVL library does not add quotes to these names, and then it cannot read them. */
	private static final Set<String> KEYWORDS = Set.of("include", "features", "imports", "namespace", "as", "constraint",
			"constraints", "cardinality", "String", "Boolean", "Integer", "Real", "len", "sum", "avg", "floor", "ceil", "Type",
			"Arithmetic", "or", "alternative", "optional", "mandatory", "true", "false");
	/** The constraints at a feature are written like all others. */
	private static final Set<String> CONSTRAINTS = Set.of("constraint", "constraints");

	private KconfigFeatureText() {
	}

	public static String write(final Feature feature) {
		Feature copy = new Feature(PLACEHOLDER);
		copy.setCardinality(feature.getCardinality());
		feature.getAttributes().forEach((key, value) -> {
			if (!CONSTRAINTS.contains(key)) {
				copy.getAttributes().put(key, value);
			}
		});
		String name = feature.getFeatureName();
		boolean needsQuotes = !name.matches("[A-Za-z]\\w*") || KEYWORDS.contains(name);
		return (feature.getFeatureType() == null ? "" : feature.getFeatureType().getName() + " ")
				+ (needsQuotes ? "\"" + name + "\"" : name) + copy.toStringAsRoot("").strip().substring(PLACEHOLDER.length());
	}

	/** Reads all texts at once, because this is much faster. Texts that are not valid are left out. */
	public static Map<String, Feature> read(final Set<String> texts) {
		if (texts.isEmpty()) {
			return Map.of();
		}
		try {
			return parse(List.copyOf(texts));
		} catch (RuntimeException e) {
			Map<String, Feature> result = new HashMap<>();
			for (String text : texts) {
				try {
					result.putAll(parse(List.of(text)));
				} catch (RuntimeException single) {
					LOGGER.warn("The metadata \"{}\" is ignored, it is not a valid feature", text);
				}
			}
			return result;
		}
	}

	private static Map<String, Feature> parse(List<String> texts) {
		// The name of the root contains a character that no feature of a normal model has
		StringBuilder model = new StringBuilder("features\n\t\"# root\"\n\t\toptional\n");
		texts.forEach(text -> model.append("\t\t\t").append(text).append('\n'));
		List<Feature> features = new UVLModelFactory().parse(model.toString()).getRootFeature().getChildren().getFirst().getFeatures();
		if (features.size() != texts.size() || features.stream().anyMatch(f -> !f.getChildren().isEmpty())) {
			throw new IllegalStateException("Not every line is a feature");
		}
		Map<String, Feature> result = new HashMap<>();
		for (int i = 0; i < texts.size(); i++) {
			result.put(texts.get(i), features.get(i));
		}
		return result;
	}

	/**
	 * Whether the way back creates the same feature without any metadata.
	 *
	 * @param node     the symbol with the prompt and the value
	 * @param defaults the default values of the choices below the feature
	 */
	public static boolean isRestored(final Feature feature, final KconfigNode node, final List<String> defaults) {
		Cardinality cardinality = feature.getCardinality();
		return feature.getFeatureName().equals(node.getName()) && feature.getFeatureType() == typeOf(node)
				&& (cardinality == null || cardinality.equals(Cardinality.getStandardFeatureCardinality()))
				&& toText(feature).equals(restoredAttributes(node, defaults));
	}

	/** Returns null for a bool symbol, because most features have no type. */
	public static FeatureType typeOf(final KconfigNode node) {
		return node instanceof KconfigIntNode ? FeatureType.INT : node instanceof KconfigStringNode ? FeatureType.STRING : null;
	}

	private static Map<String, String> toText(Feature feature) {
		return feature.getAttributes().entrySet().stream().filter(e -> !CONSTRAINTS.contains(e.getKey()))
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
			result.getAttributes().put(KconfigDefaults.DEFAULT_ATTRIBUTE,
					new Attribute<>(KconfigDefaults.DEFAULT_ATTRIBUTE, String.join(KconfigDefaults.SEPARATOR, defaults), result));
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
		if (typeOf(node) == null && node.getPrompt() == null && node.getDefaults().equals(List.of("y"))) {
			attributes.remove(KconfigDefaults.DEFAULT_ATTRIBUTE);
			attributes.remove(DefaultModelTransformationProperties.HIDDEN_ATTRIBUTE);
		}
		if (node.getPrompt() != null) {
			// The feature can never be selected, and there is a constraint for this
			attributes.remove(DefaultModelTransformationProperties.HIDDEN_ATTRIBUTE);
		}
		if (node instanceof KconfigIntNode && node.getDefaults().equals(List.of(node instanceof KconfigHexNode ? "0x0" : "0"))) {
			attributes.remove(KconfigDefaults.DEFAULT_ATTRIBUTE);
		}
		feature.getAttributes().clear();
		feature.getAttributes().putAll(attributes);
	}
}
