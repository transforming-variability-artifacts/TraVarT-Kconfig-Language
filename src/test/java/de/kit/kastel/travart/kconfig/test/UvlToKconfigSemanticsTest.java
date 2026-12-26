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

import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;

import at.jku.cps.travart.core.io.UVLDeserializer;
import at.jku.cps.travart.core.io.UVLSerializer;
import de.kit.kastel.travart.kconfig.io.KconfigModelSerializer;
import de.kit.kastel.travart.kconfig.transformation.oneway.KconfigModelOneWayTransformer;
import de.vill.model.FeatureModel;

/**
 * Checks that the Kconfig file written for a UVL model still allows exactly the
 * same configurations. The disabled tests show the known defects, see the
 * numbers in the pull request plan. Enable a test when its defect is fixed.
 */
class UvlToKconfigSemanticsTest {

	private static final String OPTIONAL_FEATURES = """
			features
				Root
					optional
						A
						B
						C
			constraints
				%s
			""";

	private static void assertSameConfigurations(String uvl) throws Exception {
		FeatureModel model = new UVLDeserializer().deserialize(uvl, UVLSerializer.UVL_FORMAT);
		Set<Set<String>> expected = UvlConfigurations.of(model);
		Set<String> features = model.getFeatureMap().keySet();
		String kconfig = new KconfigModelSerializer().serialize(new KconfigModelOneWayTransformer().transform(model));

		// The second symbol OPT_X of an or group also stands for the feature X
		Set<Set<String>> actual = KconfigConfigurations.of(kconfig).stream().map(c -> {
			Set<String> selected = c.stream().map(s -> s.replaceFirst("^OPT_", "")).collect(Collectors.toCollection(TreeSet::new));
			selected.retainAll(features);
			return selected;
		}).collect(Collectors.toSet());
		assertEquals(sorted(expected), sorted(actual), () -> uvl + "\n" + kconfig);
	}

	private static String sorted(Set<Set<String>> configurations) {
		return configurations.stream().map(c -> new TreeSet<>(c).toString()).sorted().collect(Collectors.joining("\n"));
	}

	@Test
	void optionalFeatures() throws Exception {
		assertSameConfigurations("""
				features
					Root
						optional
							A
								optional
									B
							C
				""");
	}

	@Test
	void mandatoryFeature() throws Exception {
		assertSameConfigurations("""
				features
					Root
						optional
							A
								mandatory
									M
				""");
	}

	@Test
	void nestedMandatoryFeatures() throws Exception {
		assertSameConfigurations("""
				features
					Root
						mandatory
							M
								mandatory
									M1
										mandatory
											M2
								optional
									A
										mandatory
											A1
												mandatory
													A2
												optional
													B
				""");
	}

	@Test
	void alternativeGroup() throws Exception {
		assertSameConfigurations("""
				features
					Root
						optional
							P
								alternative
									X
									Y
				""");
	}

	@Test
	void groupWithAtMostOneFeature() throws Exception {
		assertSameConfigurations("""
				features
					Root
						optional
							P
								[0..1]
									X
									Y
				""");
	}

	@Test
	void orGroup() throws Exception {
		assertSameConfigurations("""
				features
					Root
						or
							X
							Y
							Z
				""");
	}

	@Test
	void implication() throws Exception {
		assertSameConfigurations(OPTIONAL_FEATURES.formatted("A => B"));
	}

	@Test
	void exclusion() throws Exception {
		assertSameConfigurations(OPTIONAL_FEATURES.formatted("A => !B"));
	}

	@Test
	void implicationWithTwoConditions() throws Exception {
		assertSameConfigurations(OPTIONAL_FEATURES.formatted("A & B => C"));
	}

	@Test
	@Disabled("K4: the constraint is written as A depends on B")
	void k4ImplicationOfNegatedFeature() throws Exception {
		assertSameConfigurations(OPTIONAL_FEATURES.formatted("!A => B"));
	}

	@Test
	@Disabled("K5: the constraint is lost")
	void k5Or() throws Exception {
		assertSameConfigurations(OPTIONAL_FEATURES.formatted("A | B"));
	}

	@Test
	@Disabled("K5: the constraint is lost")
	void k5Equivalence() throws Exception {
		assertSameConfigurations(OPTIONAL_FEATURES.formatted("A <=> B"));
	}

	@Test
	@Disabled("K5: the constraint is lost")
	void k5SingleFeature() throws Exception {
		assertSameConfigurations(OPTIONAL_FEATURES.formatted("A"));
	}

	@Test
	void implicationWithOr() throws Exception {
		assertSameConfigurations(OPTIONAL_FEATURES.formatted("A => B | C"));
	}

	@Test
	void implicationWithAnd() throws Exception {
		assertSameConfigurations(OPTIONAL_FEATURES.formatted("A => B & C"));
	}

	@Test
	@Disabled("K16: the groups below a member of an alternative group are lost")
	void k16NestedAlternativeGroups() throws Exception {
		assertSameConfigurations("""
				features
					Root
						alternative
							P
								alternative
									P1
									P2
							Q
				""");
	}

	@Test
	@Disabled("K17: the constraint switches M off instead of its parent")
	void k17ConstraintOnMandatoryFeature() throws Exception {
		assertSameConfigurations("""
				features
					Root
						mandatory
							M
						optional
							B
				constraints
					M => B
				""");
	}

	@Test
	void rootFeatureIsAlwaysSelected() throws Exception {
		assertSameConfigurations("""
				features
					Root
						optional
							A
				""");
	}
}
