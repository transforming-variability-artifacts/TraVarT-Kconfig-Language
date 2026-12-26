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

import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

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
		String kconfig = new KconfigModelSerializer().serialize(new KconfigModelOneWayTransformer().transform(model));

		// There are no other symbols than the features, so the number of configurations is also the same
		assertEquals(sorted(expected), sorted(KconfigConfigurations.of(kconfig)), () -> uvl + "\n" + kconfig);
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
	void orGroupWithOneFeature() throws Exception {
		assertSameConfigurations("""
				features
					Root
						optional
							A
								or
									X
				""");
	}

	@Test
	void severalOrGroups() throws Exception {
		assertSameConfigurations("""
				features
					Root
						or
							A
							B
						or
							C
							D
							E
				""");
	}

	private static Stream<Arguments> groupsBelowMembers() {
		List<String> groups = List.of("optional", "mandatory", "alternative", "or", "[0..1]");
		return Stream.of("alternative", "or", "[0..1]").flatMap(g -> groups.stream().map(h -> Arguments.of(g, h)));
	}

	/** Three levels, so that the lowest group is not a direct child of a member. */
	@ParameterizedTest
	@MethodSource
	void groupsBelowMembers(String group, String below) throws Exception {
		assertSameConfigurations("""
				features
					Root
						optional
							P
								%1$s
									X
										%2$s
											X1
												%1$s
													X11
													X12
											X2
										optional
											X3
									Y
										mandatory
											Y1
												%2$s
													Y11
													Y12
				""".formatted(group, below));
	}

	/** A is switched on if B and C are off, because it is the only one without a constraint. */
	@Test
	void orGroupWithConstraints() throws Exception {
		assertSameConfigurations("""
				features
					Root
						or
							A
							B
							C
						optional
							D
				constraints
					C => D
					D => !B
				""");
	}

	@Test
	void orGroupBelowKconfigAttributes() throws Exception {
		assertSameConfigurations("""
				features
					Root
						optional
							P
						or
							A {visible 'P', prompt 'A'}
							B {visible 'P', prompt 'B', default 'y'}
				constraints
					!P => !A
					!P => B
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
	void nestedAlternativeGroups() throws Exception {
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
