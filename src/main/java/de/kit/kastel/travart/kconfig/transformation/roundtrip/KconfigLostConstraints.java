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

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import de.kit.kastel.travart.kconfig.model.KconfigMetadata;
import de.kit.kastel.travart.kconfig.model.KconfigMetadata.Kind;
import de.kit.kastel.travart.kconfig.model.KconfigNode;
import de.vill.main.UVLModelFactory;
import de.vill.model.FeatureModel;

/**
 * Adds the constraints that Kconfig cannot express, for example
 * <code>A => sum(cost) &lt; 6</code>. The metadata contains them as they are written
 * in UVL.
 */
final class KconfigLostConstraints {

	private static final Logger LOGGER = LogManager.getLogger();

	private KconfigLostConstraints() {
	}

	/**
	 * A constraint can use features and attributes, so it is read together with the
	 * model. This is only done if there is such a constraint.
	 *
	 * @param model the model with the original names and attributes
	 */
	static FeatureModel restore(FeatureModel model, List<KconfigNode> nodes) {
		Set<String> existing = model.getConstraints().stream().map(c -> c.toString(true, "")).collect(Collectors.toSet());
		List<String> texts = nodes.stream().flatMap(n -> n.getMetadata().stream()).filter(m -> m.kind() == Kind.CONSTRAINT)
				.map(KconfigMetadata::feature).distinct().filter(t -> !existing.contains(t)).toList();
		if (texts.isEmpty()) {
			return model;
		}
		Optional<FeatureModel> all = read(model, texts);
		if (all.isPresent()) {
			return all.get();
		}
		List<String> valid = new ArrayList<>();
		for (String text : texts) {
			if (read(model, List.of(text)).isPresent()) {
				valid.add(text);
			} else {
				LOGGER.warn("The metadata \"constraint {}\" does not fit to the model, it is ignored", text);
			}
		}
		return valid.isEmpty() ? model : read(model, valid).orElse(model);
	}

	private static Optional<FeatureModel> read(FeatureModel model, List<String> constraints) {
		StringBuilder text = new StringBuilder(model.toString());
		if (model.getOwnConstraints().isEmpty()) {
			text.append("\nconstraints\n");
		}
		constraints.forEach(c -> text.append('\t').append(c).append('\n'));
		try {
			FeatureModel result = new UVLModelFactory().parse(text.toString());
			// Without the attribute, the library reads A.cost < 5 as A < 5
			List<String> added = result.getOwnConstraints().stream().skip(model.getOwnConstraints().size())
					.map(c -> withoutFormat(c.toString(true, ""))).toList();
			boolean isComplete = added.equals(constraints.stream().map(KconfigLostConstraints::withoutFormat).toList())
					&& result.getFeatureMap().keySet().equals(model.getFeatureMap().keySet());
			return isComplete ? Optional.of(result) : Optional.empty();
		} catch (RuntimeException e) {
			LOGGER.debug("The model cannot be read with the constraints {}", constraints, e);
			return Optional.empty();
		}
	}

	private static String withoutFormat(String constraint) {
		return constraint.replaceAll("[\\s\"()]", "");
	}
}
