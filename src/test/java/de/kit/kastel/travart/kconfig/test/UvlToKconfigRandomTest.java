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
package de.kit.kastel.travart.kconfig.test;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;

import at.jku.cps.travart.core.io.UVLDeserializer;
import de.kit.kastel.travart.kconfig.io.KconfigModelSerializer;
import de.kit.kastel.travart.kconfig.transformation.oneway.KconfigModelOneWayTransformer;
import de.vill.model.FeatureModel;

/**
 * Checks random configurations of the Kconfig files that are written for the
 * large set of UVL models: they must be valid in the UVL model.
 */
class UvlToKconfigRandomTest {

	private static final int CONFIGURATIONS_PER_MODEL = 6;

	/** Known defects. Lower the number if a fix makes more models correct. */
	private static final int KNOWN_WRONG_MODELS = 190;

	private static boolean isCorrect(File file) throws Exception {
		FeatureModel model = new UVLDeserializer().deserializeFromFile(file);
		Collection<Set<String>> configurations;
		try {
			String kconfig = new KconfigModelSerializer().serialize(new KconfigModelOneWayTransformer().transform(model));
			configurations = KconfigConfigurations.random(kconfig, CONFIGURATIONS_PER_MODEL,
					new Random(file.getName().hashCode()));
		} catch (IllegalStateException | IllegalArgumentException e) {
			return false; // Dependency loop, found by the plugin or by the test
		}
		return configurations.stream().allMatch(c -> UvlConfigurations.isValid(model, c));
	}

	@Test
	void randomConfigurationsAreValidInUvl() throws Exception {
		List<File> files = Stream.of(new File(getClass().getResource("/uvl2kc").toURI()).listFiles())
				.filter(f -> f.getName().endsWith(".uvl")).sorted(Comparator.comparing(File::getName)).toList();
		List<String> wrong = new ArrayList<>();
		for (File file : files) {
			if (!isCorrect(file)) {
				wrong.add(file.getName());
			}
		}
		assertEquals(KNOWN_WRONG_MODELS, wrong.size(),
				() -> wrong.size() + " of " + files.size() + " models are wrong: " + wrong);
	}
}
