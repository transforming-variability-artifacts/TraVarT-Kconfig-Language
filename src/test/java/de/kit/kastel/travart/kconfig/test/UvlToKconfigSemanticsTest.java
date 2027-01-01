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
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import at.jku.cps.travart.core.helpers.TraVarTUtils;
import at.jku.cps.travart.core.io.UVLDeserializer;
import at.jku.cps.travart.core.io.UVLSerializer;
import de.kit.kastel.travart.kconfig.io.KconfigFormat;
import de.kit.kastel.travart.kconfig.io.KconfigModelDeserializer;
import de.kit.kastel.travart.kconfig.io.KconfigModelSerializer;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import de.kit.kastel.travart.kconfig.transformation.oneway.KconfigModelOneWayTransformer;
import de.vill.model.FeatureModel;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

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
        return configurations.stream()
                .map(c -> new TreeSet<>(c).toString())
                .sorted()
                .collect(Collectors.joining("\n"));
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
        return Stream.of("alternative", "or", "[0..1]")
                .flatMap(g -> groups.stream().map(h -> Arguments.of(g, h)));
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

    /** They have the same meaning as the constraints in their own section. */
    @Test
    void constraintsAtFeatures() throws Exception {
        assertSameConfigurations(
                "features\n\tRoot\n\t\toptional\n\t\t\tA\n\t\t\tB\n\t\t\tC {constraint A => B}\n\t\t\tD {constraints [B => C, !A | C]}\n");
    }

    /** Such a feature has no hash. */
    @Test
    void constraintsAtFeaturesAboutThemselves() throws Exception {
        assertSameConfigurations(
                "features\n\tRoot\n\t\toptional\n\t\t\tA\n\t\t\tB {constraint B => A}\n\t\tmandatory\n\t\t\tC {constraint C => A}\n");
    }

    @Test
    void implicationWithTwoConditions() throws Exception {
        assertSameConfigurations(OPTIONAL_FEATURES.formatted("A & B => C"));
    }

    @Test
    void implicationOfNegatedFeature() throws Exception {
        assertSameConfigurations(OPTIONAL_FEATURES.formatted("!A => B"));
    }

    @Test
    void orConstraint() throws Exception {
        assertSameConfigurations(OPTIONAL_FEATURES.formatted("A | B"));
    }

    @Test
    void equivalence() throws Exception {
        assertSameConfigurations(OPTIONAL_FEATURES.formatted("A <=> B"));
    }

    @Test
    void singleFeature() throws Exception {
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

    /** M is always selected, so B is too, although it is optional. */
    @Test
    void constraintOnFeatureThatIsAlwaysSelected() throws Exception {
        assertSameConfigurations("""
				features
					Root
						mandatory
							M
						optional
							P
								alternative
									B
									C
							D
						[0..1]
							E
							F
				constraints
					M => B
					B => F
					F => !D
				""");
    }

    private static final String FEATURES_WITH_GROUPS = """
			features
				Root
					optional
						P
							mandatory
								M
							optional
								P1
									optional
										P11
						Q
							mandatory
								N
						X
							alternative
								X1
								X2
							or
								Y1
								Y2
			constraints
				%s
			""";

    /**
     * The constraint is on a mandatory feature, below the own parent, in both
     * directions, or on the members of a group.
     */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "M => Q",
                "M => !Q",
                "M => N",
                "Q => M",
                "M => P11",
                "M => !P11",
                "M => X1",
                "M => !X1",
                "M => Y2",
                "M => !Y2",
                "X1 => M",
                "X1 => !M",
                "Y1 => M",
                "X1 => Y1",
                "Y1 => X1",
                "Y1 => Y2",
                "X1 => !Y1",
                "X1 => X2",
                "M => Q | X",
                "M => N; N => M",
                "P => Q; Q => X; X => P",
                "P11 => Q; Q => P11",
                "M => !N; N => !M",
                "X1 => Q; Q => X1",
                "Y1 => Q; Q => Y1",
                "Y1 => Q; Y2 => Q",
                "X1 => Q; X2 => P",
                "Y1 => P; Y2 => P; P => Q",
                "M => N; N => X1; X1 => Y2",
                "P1 => X2; X2 => P11",
                "Q => !X1; Q => Y2",
                "Q => P; M => Q | X"
            })
    void constraintsOnMandatoryFeaturesAndGroups(String constraints) throws Exception {
        assertSameConfigurations(FEATURES_WITH_GROUPS.formatted(constraints.replace("; ", "\n\t")));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "A | B | C",
                "!A | !B | C",
                "A <=> B | C",
                "A <=> B & !C",
                "A => (B <=> C)",
                "(A | B) & (B | C)",
                "!(A & B)",
                "!(A <=> B)",
                "A | !A",
                "(A & B) | (A & C) | (B & C)"
            })
    void otherConstraints(String constraint) throws Exception {
        assertSameConfigurations(OPTIONAL_FEATURES.formatted(constraint));
    }

    /** One constraint switches a feature on, and the other one forbids it. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "A => B; C => !B",
                "A => B | C; B => A | C",
                "A | B; B => C; C => !A",
                "Q => X1; P => X2",
                "Q | X1; P | X2",
                "X1 => P; X2 => !P; X => Q",
                "X1 | Q; P => !X",
                "Y1 => P; Y2 => Q; P => !Q",
                "P11 | Q; Q => !X",
                "M | N; M => Y1; N => !Y1"
            })
    void constraintsThatContradictEachOther(String constraints) throws Exception {
        String model = constraints.contains("C") ? OPTIONAL_FEATURES : FEATURES_WITH_GROUPS;
        assertSameConfigurations(model.formatted(constraints.replace("; ", "\n\t")));
    }

    /** The user could leave a choice with "optional" empty, so the group is written without a choice if necessary. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "X1 => P",
                "X1 | P",
                "P => X1",
                "P => X11",
                "X1 | X2",
                "P <=> X2",
                "P => !X1",
                "P => X1; Q => X2",
                "X => P"
            })
    void groupWithAtMostOneFeatureAndConstraints(String constraints) throws Exception {
        assertSameConfigurations("""
				features
					Root
						optional
							P
							Q
							X
								[0..1]
									X1
										optional
											X11
									X2
									X3
				constraints
					%s
				""".formatted(constraints.replace("; ", "\n\t")));
    }

    /** Every feature of the group has a condition, and the feature above the group is always selected. */
    @ParameterizedTest
    @ValueSource(strings = {"or", "alternative"})
    void groupBelowRootIsNeverEmpty(String group) throws Exception {
        assertSameConfigurations("""
				features
					Root
						%s
							A
							B
							C
						optional
							D
							E
				constraints
					A => D
					B => E
					C => !D & E
				""".formatted(group));
    }

    /** The way back gives the same constraint again. */
    @ParameterizedTest
    @CsvSource({
        "A <=> B, y if B, A <=> B",
        "A <=> B | C, y if B || C, A <=> B | C",
        "B & C <=> A, y if B && C, A <=> B & C",
        "A <=> !B, y if !B, A <=> !B",
        "A => B; B => A, y if B, A <=> B"
    })
    void featureThatFollowsOthers(String constraints, String defaultValue, String constraintAfterWayBack)
            throws Exception {
        String uvl = OPTIONAL_FEATURES.formatted(constraints.replace("; ", "\n\t"));
        assertSameConfigurations(uvl);
        String kconfig = new KconfigModelSerializer()
                .serialize(new KconfigModelOneWayTransformer()
                        .transform(new UVLDeserializer().deserialize(uvl, UVLSerializer.UVL_FORMAT)));
        KconfigModel model = new KconfigModelDeserializer().deserialize(kconfig, KconfigFormat.getInstance());
        assertNull(model.get("A").getPrompt());
        assertEquals(List.of(defaultValue), model.get("A").getDefaults());

        FeatureModel back = new KconfigModelOneWayTransformer().transform(model);
        // The released UVL library writes !(A) instead of !A
        assertEquals(
                List.of(constraintAfterWayBack),
                TraVarTUtils.getOwnConstraints(back).stream()
                        .map(c -> c.toString().replaceAll("!\\((\\w+)\\)", "!$1"))
                        .toList());
    }

    /** Not possible in a choice or with other conditions, but the configurations are still the same. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "X1 <=> P",
                "P <=> X1",
                "X1 <=> Y1",
                "P11 <=> Q",
                "M <=> N",
                "P <=> Q; Q <=> X",
                "P <=> Q | X; Q => !X",
                "P <=> Q; P1 <=> X1; Y1 <=> P11",
                "P1 <=> !X",
                "P <=> M",
                "Y1 <=> !Y2"
            })
    void equivalencesWithGroups(String constraints) throws Exception {
        assertSameConfigurations(FEATURES_WITH_GROUPS.formatted(constraints.replace("; ", "\n\t")));
    }

    @Test
    void modelWithoutConfigurationIsStillWritten() throws Exception {
        String uvl = OPTIONAL_FEATURES.formatted("Root => A\n\tRoot => !A");
        FeatureModel model = new UVLDeserializer().deserialize(uvl, UVLSerializer.UVL_FORMAT);
        assertFalse(new KconfigModelSerializer()
                .serialize(new KconfigModelOneWayTransformer().transform(model))
                .isEmpty());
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

    private static String toKconfig(String uvl) throws Exception {
        return new KconfigModelSerializer()
                .serialize(new KconfigModelOneWayTransformer()
                        .transform(new UVLDeserializer().deserialize(uvl, UVLSerializer.UVL_FORMAT)));
    }

    /**
     * Kconfig does not allow a loop, also if a default value is only a suggestion. An
     * example is VIRTUAL_MEM_MAP in arch/ia64/Kconfig of Linux.
     */
    @Test
    void suggestedDefaultValueCreatesNoLoop() throws Exception {
        String uvl = """
				features
					Root
						optional
							A {default 'y if X'}
						mandatory
							C
								alternative
									X
									Y
				constraints
					Y => A
				""";
        assertSameConfigurations(uvl);
        String kconfig = toKconfig(uvl);
        assertTrue(kconfig.contains("config A\n\tbool \"A\" if !Y\n\tdefault y"), kconfig);
        assertFalse(kconfig.contains("depends on A"), kconfig);
    }

    /** B depends on A, so a loop cannot be avoided. */
    @Test
    void suggestedDefaultValueIsLeftOutIfNoOrderIsPossible() throws Exception {
        String kconfig = toKconfig("""
				features
					Root
						optional
							A {default 'y if B; n if C'}
								optional
									B
							C
				""");
        assertTrue(kconfig.contains("config A\n\tbool \"A\"\n\tdefault n if C\n\tdepends on Root\n"), kconfig);
    }

    /** Both sides of the equivalence could follow the other one, but the user can only choose A. */
    @Test
    void hiddenSideOfAnEquivalenceFollowsTheOther() throws Exception {
        for (String constraint : List.of("A <=> B", "B <=> A")) {
            String kconfig = toKconfig(
                    "features\n\tRoot\n\t\toptional\n\t\t\tA\n\t\t\tB {hidden true, default 'y if A'}\nconstraints\n\t"
                            + constraint + "\n");
            assertTrue(kconfig.contains("config A\n\tbool \"A\"\n\tdepends on Root\n\n"), kconfig);
        }
    }

    /** Every number of features is possible in one of these, and also more than there are. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "[0..1]", "[0..2]", "[0..4]", "[1..1]", "[1..2]", "[1..3]", "[1..9]", "[2]", "[2..3]", "[3..4]", "[4]",
                "[4..9]"
            })
    void groupCardinality(String cardinality) throws Exception {
        String group = "features\n\tRoot\n\t\toptional\n\t\t\tP\n\t\t\t\t" + cardinality
                + "\n\t\t\t\t\tA\n\t\t\t\t\tB\n\t\t\t\t\tC\n\t\t\t\t\t\toptional\n\t\t\t\t\t\t\tC1\n\t\t\t\t\tD\n";
        assertSameConfigurations(group);
        assertSameConfigurations(group + "constraints\n\tA => B\n\tC | D\n");
        assertSameConfigurations(group + "constraints\n\tA => !B\n\tC1 <=> P\n");
    }

    @Test
    void severalGroupsWithACardinality() throws Exception {
        assertSameConfigurations("""
				features
					Root
						[1..2]
							A
							B
							C
						[1..2]
							D
								[2..3]
									D1
									D2
									D3
							E
				constraints
					A => D1
					!B | E
				""");
    }

    @Test
    void groupCardinalityUsesDependsOnAndDefault() throws Exception {
        String kconfig = toKconfig("features\n\tRoot\n\t\t[1..2]\n\t\t\tA\n\t\t\tB\n\t\t\tC\n");
        assertTrue(kconfig.contains("config A\n\tbool \"A\"\n\tdepends on Root\n\n"), kconfig);
        assertTrue(kconfig.contains("config B\n\tbool \"B\"\n\tdepends on Root\n\n"), kconfig);
        assertTrue(kconfig.contains("config C\n\tbool \"C\" if A || B\n\tdefault y\n"), kconfig);
    }

    /** There would be 2,042,975 conditions. The features are still there. */
    @Test
    void veryLargeGroupKeepsItsFeatures() throws Exception {
        StringBuilder uvl = new StringBuilder("features\n\tRoot\n\t\t[0..8]\n");
        for (int i = 0; i < 25; i++) {
            uvl.append("\t\t\tX").append(i).append('\n');
        }
        String kconfig = toKconfig(uvl.toString());
        for (int i = 0; i < 25; i++) {
            assertTrue(kconfig.contains("config X" + i + "\n"), kconfig);
        }
    }

    /** Kconfig cannot create copies, so the feature is written once. */
    @Test
    void featureCardinalityIsLost() throws Exception {
        assertTrue(toKconfig("features\n\tRoot\n\t\toptional\n\t\t\tA cardinality [1..3]\n")
                .contains("config A\n"));
    }
}
