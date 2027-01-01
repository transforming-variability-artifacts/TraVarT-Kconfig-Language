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
import static org.junit.jupiter.api.Assertions.assertTrue;

import at.jku.cps.travart.core.common.IModelTransformer;
import at.jku.cps.travart.core.helpers.TraVarTUtils;
import at.jku.cps.travart.core.io.UVLDeserializer;
import at.jku.cps.travart.core.io.UVLSerializer;
import de.kit.kastel.travart.kconfig.io.KconfigModelSerializer;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import de.kit.kastel.travart.kconfig.transformation.oneway.KconfigModelOneWayTransformer;
import de.kit.kastel.travart.kconfig.transformation.roundtrip.KconfigModelRoundtripTransformer;
import de.vill.model.Feature;
import de.vill.model.FeatureModel;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The comments that ROUNDTRIP writes for a model that was written in UVL, and how
 * they restore its structure.
 */
class KconfigMetadataTest {

    private static final String CAR = """
			features
				Car
					mandatory
						Engine
							alternative
								Gas
								Electric
					optional
						Radio
							[0..1]
								DAB
								FM
			""";

    private static String write(String uvl, IModelTransformer<KconfigModel> strategy) throws Exception {
        FeatureModel model = new UVLDeserializer().deserialize(uvl, UVLSerializer.UVL_FORMAT);
        return new KconfigModelSerializer().serialize(strategy.transform(model));
    }

    private static String write(String uvl) throws Exception {
        return write(uvl, new KconfigModelRoundtripTransformer());
    }

    private static FeatureModel read(String kconfig) throws Exception {
        return KconfigModuleTest.toUvl(kconfig, new KconfigModelRoundtripTransformer());
    }

    /** The tree without attributes, for example <code>Car(mandatory Engine)</code>. */
    private static String tree(Feature feature) {
        String groups = feature.getChildren().stream()
                .map(g -> (g.getCardinality() == null ? g.GROUPTYPE.toString().toLowerCase() : g.getCardinality()) + " "
                        + g.getFeatures().stream()
                                .map(KconfigMetadataTest::tree)
                                .sorted()
                                .collect(Collectors.joining(", ")))
                .sorted()
                .collect(Collectors.joining("; "));
        return feature.getFeatureName() + (groups.isEmpty() ? "" : "(" + groups + ")");
    }

    private static String tree(String uvl) throws Exception {
        return tree(
                new UVLDeserializer().deserialize(uvl, UVLSerializer.UVL_FORMAT).getRootFeature());
    }

    private static List<String> metadata(String kconfig) {
        return allMetadata(kconfig).stream()
                .filter(l -> !l.startsWith("# travart: feature "))
                .toList();
    }

    private static List<String> allMetadata(String kconfig) {
        return kconfig.lines()
                .map(String::strip)
                .filter(l -> l.startsWith("#"))
                .sorted()
                .toList();
    }

    /** A changed file can have a feature Kconfig-Root, which is not in Kconfig. */
    private static void assertSameConfigurations(String kconfig) throws Exception {
        Set<Set<String>> expected = KconfigConfigurations.of(kconfig);
        Set<String> symbols = kconfig.lines()
                .map(String::strip)
                .filter(l -> l.startsWith("config "))
                .map(l -> l.substring(7))
                .collect(Collectors.toSet());
        Set<Set<String>> actual = UvlConfigurations.of(read(kconfig));
        assertEquals(expected.size(), actual.size(), kconfig);
        assertEquals(
                expected,
                actual.stream()
                        .map(c -> c.stream().filter(symbols::contains).collect(Collectors.toSet()))
                        .collect(Collectors.toSet()),
                kconfig);
    }

    @Test
    void commentsAreDirectlyAboveTheElements() throws Exception {
        String kconfig = write(CAR);
        assertEquals(
                List.of("# travart: [0..1] Radio", "# travart: alternative Engine", "# travart: root"),
                metadata(kconfig));
        assertTrue(kconfig.startsWith("# travart: root\nconfig Car\n"), kconfig);
        assertTrue(kconfig.contains("# travart: alternative Engine\nchoice\n\tprompt \"ALT_0_Engine\"\n"), kconfig);
    }

    @Test
    void onlyRoundTripUsesMetadata() throws Exception {
        assertEquals(
                List.of(), allMetadata(write(CAR.replace("DAB", "DAB {cost 3}"), new KconfigModelOneWayTransformer())));
        FeatureModel model = KconfigModuleTest.toUvl(write(CAR), new KconfigModelOneWayTransformer());
        assertEquals("Kconfig-Root", model.getRootFeature().getFeatureName());
        assertTrue(TraVarTUtils.getFeatureMapFromRoot(model.getRootFeature()).containsKey("ALT_0_Engine"));
    }

    /** A model from Kconfig has the root Kconfig-Root, and its choices are not helpers. */
    @Test
    void modelsFromKconfigHaveNoMetadata() throws Exception {
        String kconfig = "choice\n\tprompt \"P\"\n\nconfig A\n\tbool \"A\"\n\nconfig B\n\tbool \"B\"\n\nendchoice\n";
        KconfigModelRoundtripTransformer strategy = new KconfigModelRoundtripTransformer();
        assertEquals(List.of(), allMetadata(new KconfigModelSerializer().serialize(strategy.transform(read(kconfig)))));
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "",
                "constraints\n\tRadio => Gas\n",
                "constraints\n\tDAB => Gas\n\tFM => Gas\n",
                // The conditions are written at the symbols of the choice, so the choice has a condition too
                "constraints\n\tGas => Radio\n\tElectric => !Radio\n",
                "constraints\n\tGas => FM\n\tElectric => !FM\n"
            })
    void structureIsRestored(String constraints) throws Exception {
        FeatureModel back = read(write(CAR + constraints));
        assertEquals(tree(CAR), tree(back.getRootFeature()));
        assertSameConfigurations(write(CAR + constraints));
    }

    /** The constraints decide about some features, so Kconfig needs another structure. The helpers are still removed. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "Gas => Radio\n\tElectric => Radio",
                "Gas => !Radio\n\tElectric => DAB | FM",
                "!DAB & !FM",
                "!Radio"
            })
    void noHelperIsLeft(String constraints) throws Exception {
        String kconfig = write(CAR + "constraints\n\t" + constraints + "\n");
        assertEquals(
                Set.of("Car", "Engine", "Gas", "Electric", "Radio", "DAB", "FM"),
                TraVarTUtils.getFeatureMapFromRoot(read(kconfig).getRootFeature())
                        .keySet());
        assertSameConfigurations(kconfig);
    }

    @Test
    void severalGroupsOfOneFeature() throws Exception {
        String uvl =
                "features\n\tR\n\t\talternative\n\t\t\tA\n\t\t\tB\n\t\talternative\n\t\t\tC\n\t\t\tD\n\t\t[0..1]\n\t\t\tE\n\t\t\tF\n";
        assertEquals(tree(uvl), tree(read(write(uvl)).getRootFeature()));
    }

    private static String group(String cardinality, String constraints) {
        return "features\n\tCar\n\t\toptional\n\t\t\tRadio\n\t\t\t\t" + cardinality
                + "\n\t\t\t\t\tDAB\n\t\t\t\t\tFM\n\t\t\t\t\tAM\n\t\t\tEco\n"
                + (constraints.isEmpty() ? "" : "constraints\n\t" + constraints + "\n");
    }

    /** Every symbol of the group has the comment. */
    @Test
    void symbolsOfAnOrGroup() throws Exception {
        String kconfig = write(group("or", ""));
        assertEquals(
                List.of("# travart: or Radio", "# travart: or Radio", "# travart: or Radio", "# travart: root"),
                metadata(kconfig));
        assertTrue(kconfig.contains("# travart: or Radio\nconfig FM\n"), kconfig);
    }

    @ParameterizedTest
    @ValueSource(strings = {"or", "[1..2]", "[2..3]", "[2..2]", "[3..3]", "[0..2]", "[0..3]"})
    void groupIsRestored(String cardinality) throws Exception {
        for (String constraints : List.of("", "Eco => !FM", "DAB => Eco", "AM & Eco => FM", "Eco | FM")) {
            String uvl = group(cardinality, constraints);
            String kconfig = write(uvl);
            assertEquals(tree(uvl), tree(read(kconfig).getRootFeature()), kconfig);
            assertSameConfigurations(kconfig);
            // Transforming it again keeps the configurations too
            String again = new KconfigModelSerializer()
                    .serialize(new KconfigModelRoundtripTransformer().transform(read(kconfig)));
            assertEquals(KconfigConfigurations.of(kconfig), KconfigConfigurations.of(again), again);
        }
    }

    /** The constraint is not needed anymore. Removing it is the task of an optimizer. */
    @Test
    void constraintOfTheGroupStays() throws Exception {
        assertEquals(1, read(write(group("or", ""))).getConstraints().size());
    }

    @Test
    void severalOrGroupsHaveANumber() throws Exception {
        String uvl =
                "features\n\tR\n\t\tor\n\t\t\tA\n\t\t\tB\n\t\tor\n\t\t\tC\n\t\t\tD\n\t\t[1..2]\n\t\t\tE\n\t\t\tF\n\t\t\tG\n";
        String kconfig = write(uvl);
        assertEquals(
                List.of(
                        "# travart: [1..2] R",
                        "# travart: [1..2] R",
                        "# travart: [1..2] R",
                        "# travart: or R",
                        "# travart: or R",
                        "# travart: or R 2",
                        "# travart: or R 2",
                        "# travart: root"),
                metadata(kconfig));
        assertEquals(tree(uvl), tree(read(kconfig).getRootFeature()));
    }

    private static Stream<Arguments> changedGroups() {
        String dab = "# travart: or Radio\nconfig DAB\n";
        return Stream.of(
                // No symbol is needed anymore
                Arguments.of("\tdefault y\n\tdepends on Radio", "\tdepends on Radio"),
                Arguments.of("bool \"AM\" if !Radio || DAB || FM", "bool \"AM\""),
                // One symbol belongs to another feature, or not to the group anymore
                Arguments.of("\tbool \"DAB\"\n\tdepends on Radio", "\tbool \"DAB\"\n\tdepends on Eco"),
                Arguments.of(dab, "config DAB\n"),
                Arguments.of("# travart: or Radio\n# travart: feature AM\nconfig AM\n", "config AM\n"),
                Arguments.of(dab, "# travart: [1..2] Radio\nconfig DAB\n"),
                Arguments.of(dab, "# travart: or Eco\nconfig DAB\n"),
                Arguments.of(dab, "# travart: or Radio 2\nconfig DAB\n"),
                // The comment is not valid
                Arguments.of(dab, "# travart: alternative Radio\nconfig DAB\n"),
                Arguments.of(dab, "# travart: or Radio x\nconfig DAB\n"),
                Arguments.of(dab, "# travart: [3..1] Radio\nconfig DAB\n"),
                Arguments.of(dab, "# travart: or\nconfig DAB\n"));
    }

    /** Kconfig decides if the group is still needed. */
    @ParameterizedTest
    @MethodSource("changedGroups")
    void changedGroup(String before, String after) throws Exception {
        String kconfig = write(group("or", ""));
        assertTrue(kconfig.contains(before), kconfig);
        assertSameConfigurations(kconfig.replace(before, after));
    }

    /** The other symbols are still a group, and the new one is optional. */
    @Test
    void newSymbolWithoutMetadata() throws Exception {
        String kconfig = write(group("or", "")) + "config New\n\tbool \"New\"\n\tdepends on Radio\n";
        assertEquals(
                "Car(optional Eco, Radio(optional New; or AM, DAB, FM))",
                tree(read(kconfig).getRootFeature()));
        assertSameConfigurations(kconfig);
    }

    @Test
    void namesThatAreNotValidInKconfig() throws Exception {
        String kconfig = write(
                "features\n\t\"My root\"\n\t\tmandatory\n\t\t\t\"A+\"\n\t\t\t\talternative\n\t\t\t\t\tB\n\t\t\t\t\tC\n");
        assertEquals(List.of("# travart: alternative A_", "# travart: root"), metadata(kconfig));
        assertEquals(
                "My root(mandatory A+(alternative B, C))", tree(read(kconfig).getRootFeature()));
    }

    /** Only Kconfig needs a default value for the root. */
    @Test
    void rootHasNoAttributes() throws Exception {
        assertEquals(Set.of(), read(write(CAR)).getRootFeature().getAttributes().keySet());
    }

    @Test
    void defaultOfAChoiceBelongsToTheFeatureAgain() throws Exception {
        FeatureModel back = read(write(CAR.replace("Radio\n", "Radio {default 'FM', prompt 'Radio'}\n")));
        assertEquals("FM", TraVarTUtils.getAttributeValue(TraVarTUtils.getFeature(back, "Radio"), "default"));
    }

    /** When somebody changed the file, Kconfig decides and the metadata is ignored. */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                // The choice can be empty now
                "prompt \"ALT_0_Engine\" | prompt \"ALT_0_Engine\"\\n\\toptional",
                // The metadata has the wrong feature or is not valid
                "alternative Engine | alternative Radio",
                "alternative Engine | alternative",
                "alternative Engine | something else",
                // The choice does not depend on the feature anymore, or on another one too
                "depends on Engine | depends on Radio",
                "depends on Engine | depends on Engine && Radio",
                // Not every symbol depends on the root anymore, or there is no root
                "config Radio\\n\\tbool \"Radio\"\\n\\tdepends on Car | config Radio\\n\\tbool \"Radio\"",
                "# travart: root | #",
                "bool\\n\\tdefault y | bool \"Text\""
            })
    void changedFile(String before, String after) throws Exception {
        String kconfig = write(CAR);
        String changed = kconfig.replace(
                before.replace("\\n", "\n").replace("\\t", "\t"),
                after.replace("\\n", "\n").replace("\\t", "\t"));
        assertFalse(changed.equals(kconfig), kconfig);
        assertSameConfigurations(changed);
    }

    @Test
    void newSymbolsAndChoicesAreKept() throws Exception {
        String kconfig = write(CAR) + "config New\n\tbool \"New\"\n\tdepends on Car\n\n"
                + "choice\n\tprompt \"Color\"\n\tdepends on Car\n\nconfig Red\n\tbool \"Red\"\n\nconfig Blue\n\tbool \"Blue\"\n\nendchoice\n";
        assertSameConfigurations(kconfig);
        assertEquals(
                "Car(mandatory Color(alternative Blue, Red), Engine(alternative Electric, Gas); optional New, Radio([0..1] DAB, FM))",
                tree(read(kconfig).getRootFeature()));
    }

    /** The choice for the first group must not get the name of the feature ALT_0_Car. */
    @Test
    void helperThatIsStillInTheModelHasItsOwnName() throws Exception {
        String uvl =
                "features\n\tCar\n\t\talternative\n\t\t\tA\n\t\t\tB\n\t\tmandatory\n\t\t\tALT_0_Car\n\t\t\t\talternative\n\t\t\t\t\tC\n\t\t\t\t\tD\n";
        assertEquals(tree(uvl), tree(read(write(uvl)).getRootFeature()));
        assertSameConfigurations(write(uvl));
    }

    /** Metadata is only a comment, so a wrong one must not stop the transformation. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "# travart: root\n",
                "# travart: alternative X\n# travart: root\n",
                "# travart:\n",
                "#travart: root\n"
            })
    void metadataAtTheWrongPlace(String comment) throws Exception {
        String file = "config A\n\tbool \"A\"\n\nconfig B\n\tbool \"B\"\n\n";
        for (String kconfig : List.of(
                comment + file,
                file + comment,
                comment + "menu \"M\"\n\n" + file + "endmenu\n",
                file.replace("\tbool \"A\"", comment + "\tbool \"A\""))) {
            assertSameConfigurations(kconfig.replace("#travart", "# travart"));
            assertEquals("Kconfig-Root", read(kconfig).getRootFeature().getFeatureName());
        }
    }

    private static final String FEATURES = """
			features
				Car {abstract true, version '1.2'}
					optional
						A
						F
			""";

    /** The feature without the ones below it, as it is written in UVL. */
    private static String line(FeatureModel model, String name) {
        return model.toString()
                .lines()
                .map(String::strip)
                .filter(l -> l.matches("(\\w+ )?\"?" + Pattern.quote(name) + "\"?( .*)?"))
                .findFirst()
                .orElse(null);
    }

    @ParameterizedTest
    @ValueSource(
            strings = {
                "F",
                "F {cost 80}",
                "F {cost 2.5, tags ['a', 'b'], info {vendor 'X'}, fast true}",
                "F {abstract true}",
                "F {prompt 'Text'}",
                "F {prompt 'F'}",
                "F {hidden true}",
                "F {visible 'A'}",
                "F {default 'y'}",
                "F {default true}",
                "F {default 'y if A; n'}",
                "Boolean F",
                "Real F",
                "Real F {default 2.5}",
                "F cardinality [1..4]",
                "Integer F",
                "Integer F {default 4}",
                "Integer F {default '4 if A'}",
                "Integer F {default 0}",
                "Integer F {default 255, hex true}",
                "Integer F {range '1 10'}",
                "String F",
                "String F {default 'two words'}",
                "String F {prompt 'Text', cost 3}"
            })
    void featureIsRestored(String feature) throws Exception {
        for (String group : List.of("optional", "mandatory", "alternative", "or", "[1..2]")) {
            for (String constraint : List.of("", "constraints\n\tF => A\n", "constraints\n\t!A => F\n")) {
                String uvl = FEATURES.replace("optional", group).replace("F\n", feature + "\n") + constraint;
                FeatureModel original = new UVLDeserializer().deserialize(uvl, UVLSerializer.UVL_FORMAT);
                FeatureModel back = read(write(uvl));
                assertEquals(line(original, "F"), line(back, "F"), uvl);
                assertEquals(line(original, "Car"), line(back, "Car"), uvl);
                assertEquals(
                        Set.of("Car", "A", "F"),
                        TraVarTUtils.getFeatureMapFromRoot(back.getRootFeature())
                                .keySet(),
                        uvl);
            }
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"My feature", "A+", "1st", "if", "y", "FCheck"})
    void nameIsRestored(String name) throws Exception {
        FeatureModel back = read(write(
                FEATURES.replace("F\n", "\"" + name + "\" {cost 3}\n") + "constraints\n\tA => \"" + name + "\"\n"));
        assertEquals(3L, TraVarTUtils.getAttributeValue(TraVarTUtils.getFeature(back, name), "cost"));
        assertEquals(
                Set.of(name),
                back.getConstraints().getFirst().getReferences().stream()
                        .map(r -> r.getIdentifier())
                        .filter(r -> !"A".equals(r))
                        .collect(Collectors.toSet()));
    }

    /** The UVL library writes them without quotes, so only the comment can be checked. */
    @Test
    void keywordOfUvlHasQuotes() throws Exception {
        assertTrue(write(FEATURES.replace("F\n", "\"String\" {cost 3}\n"))
                .contains("# travart: feature \"String\" {cost 3}\n"));
    }

    /** Most features do not lose anything in Kconfig. */
    @Test
    void onlyNeededForFeaturesThatLoseSomething() throws Exception {
        String kconfig = write(
                "features\n\tCar\n\t\toptional\n\t\t\tA\n\t\t\tB {prompt 'Text', default 'y'}\n\t\tmandatory\n\t\t\tC\n\t\t\tInteger N\n"
                        + "\t\talternative\n\t\t\tD\n\t\t\tE\n");
        assertEquals(List.of("# travart: alternative Car", "# travart: root"), allMetadata(kconfig));
    }

    /** A number that can be left out has two symbols in Kconfig, and is one feature again. */
    @Test
    void numberWithTwoSymbols() throws Exception {
        String kconfig = write(FEATURES.replace("F\n", "Integer F {default 4}\n\t\t\t\toptional\n\t\t\t\t\tG\n")
                + "constraints\n\tA => F > 2\n\tF => F >= 1 & F <= 9\n");
        assertTrue(kconfig.contains("# travart: feature Integer F {default 4}\nconfig FCheck\n"), kconfig);
        assertTrue(kconfig.contains("# travart: value FCheck\nconfig F\n"), kconfig);
        FeatureModel back = read(kconfig);
        assertEquals("Car(optional A, F(optional G))", tree(back.getRootFeature()));
        assertEquals(
                Set.of("A => F & F > 2", "A => F", "F => F >= 1 & F <= 9"),
                back.getConstraints().stream().map(Object::toString).collect(Collectors.toSet()));
    }

    /** What was changed in Kconfig is kept, and metadata that does not fit anymore is ignored. */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            quoteCharacter = '`',
            value = {
                // A new text or default value
                "bool \"F\" | bool \"New\" | F | F {prompt 'New', cost 80}",
                        "bool \"F\" | bool \"F\";default y | F | F {default 'y', cost 80}",
                // Another name or type
                "config F | config G | G | G {prompt 'F'}", "bool \"F\" | int \"F\" | F | Integer F",
                // The text is not valid
                "feature F {cost 80} | feature F {cost | F | F", "feature F {cost 80} | feature | F | F",
                "feature F {cost 80} | feature A {cost 80} | F | F", "feature F {cost 80} | feature F cost | F | F"
            })
    void changedFeature(String before, String after, String name, String expected) throws Exception {
        String kconfig = write(FEATURES.replace("F\n", "F {cost 80}\n"));
        assertTrue(kconfig.contains(before), kconfig);
        assertEquals(expected, line(read(kconfig.replace(before, after.replace(";", "\n\t"))), name));
    }

    /** Without its value, or with another condition, the two symbols cannot be one feature. */
    @Test
    void changedNumber() throws Exception {
        String kconfig = write(FEATURES.replace("F\n", "Integer F\n"));
        for (String changed : List.of(
                kconfig.replace("\tdepends on FCheck", "\tdepends on FCheck\n\tdepends on A"),
                kconfig.replace("# travart: value FCheck\n", ""),
                kconfig.replace("# travart: value FCheck", "# travart: value A"),
                kconfig.replace("feature Integer F", "feature Integer G"))) {
            assertFalse(changed.equals(kconfig), kconfig);
            assertEquals(
                    Set.of("Car", "A", "F", "FCheck"),
                    TraVarTUtils.getFeatureMapFromRoot(read(changed).getRootFeature())
                            .keySet(),
                    changed);
        }
    }

    /** Both symbols have the comment, but only one feature can have the name. */
    @Test
    void copiedSymbol() throws Exception {
        String kconfig = write(FEATURES.replace("F\n", "\"F+\" {cost 80}\n"));
        String copy = kconfig + "# travart: feature \"F+\" {cost 80}\nconfig F_2\n\tbool \"F\"\n\tdepends on Car\n";
        assertEquals(
                Set.of("Car", "A", "F_", "F_2"),
                TraVarTUtils.getFeatureMapFromRoot(read(copy).getRootFeature()).keySet());
    }

    /** The condition of the new symbol has the name in Kconfig, but the feature has its original name again. */
    @Test
    void conditionWithAnotherName() throws Exception {
        String kconfig = write(FEATURES.replace("F\n", "\"F+\"\n"))
                + "config New\n\tbool \"New\" if F_\n\tdepends on Car\n\tdepends on F_ || A\n";
        FeatureModel back = read(kconfig);
        assertEquals("New", line(back, "New"));
        assertTrue(back.getConstraints().stream().allMatch(c -> !c.toString().contains("F_")), back.toString());
    }

    private static final String WITH_VALUES = """
			features
				Car
					mandatory
						Integer N
					optional
						A {cost 3, active true}
						B {cost 4}
						"My F"
						Real Weight
						Integer M
						String S
			constraints
				A => B
			""";

    private static List<String> constraintsOf(FeatureModel model) {
        return model.getConstraints().stream().map(Object::toString).toList();
    }

    private static List<String> constraintComments(String kconfig) {
        return allMetadata(kconfig).stream()
                .filter(l -> l.startsWith("# travart: constraint "))
                .toList();
    }

    /** Kconfig cannot express them, so they are only a comment at the root. */
    @ParameterizedTest
    @ValueSource(
            strings = {
                "A => sum(cost) < 6",
                "B => Weight < 2.5",
                "A.active => B",
                "A.cost < B.cost",
                "N != 5",
                "\"My F\" => N + M > 3",
                "\"My F\" => len(S) > 2"
            })
    void constraintThatKconfigCannotExpress(String constraint) throws Exception {
        String kconfig = write(WITH_VALUES + "\t" + constraint + "\n");
        assertEquals(List.of("# travart: constraint " + constraint), constraintComments(kconfig));
        assertTrue(kconfig.startsWith("# travart: root\n# travart: "), kconfig);
        FeatureModel back = read(kconfig);
        assertEquals(1, constraintsOf(back).stream().filter(constraint::equals).count(), back.toString());
        assertEquals(tree(WITH_VALUES), tree(back.getRootFeature()));
        assertTrue(constraintsOf(back).contains("A => B"), back.toString());

        // The second time, there is still only one
        String again = new KconfigModelSerializer().serialize(new KconfigModelRoundtripTransformer().transform(back));
        assertEquals(List.of("# travart: constraint " + constraint), constraintComments(again));
        assertEquals(
                List.of(),
                allMetadata(write(WITH_VALUES + "\t" + constraint + "\n", new KconfigModelOneWayTransformer())));
    }

    /** Kconfig can express all of them. */
    @Test
    void otherConstraintsHaveNoComment() throws Exception {
        assertEquals(
                List.of(),
                constraintComments(
                        write(WITH_VALUES + "\tA => N > 3 & N < 9\n\tB => S == 'x'\n\tN >= M\n\tA <=> B\n")));
    }

    /** A constraint of a feature is added to the other ones. */
    @Test
    void constraintAtFeatureThatKconfigCannotExpress() throws Exception {
        String kconfig = write(WITH_VALUES.replace("{cost 4}", "{cost 4, constraint A => N + 1 > 3}"));
        assertEquals(List.of("# travart: constraint A => N + 1 > 3"), constraintComments(kconfig));
        assertTrue(constraintsOf(read(kconfig)).contains("A => N + 1 > 3"));
    }

    /** Only the constraints that still fit are added. */
    @ParameterizedTest
    @CsvSource(
            delimiter = '|',
            value = {
                "N != 5 | X != 5",
                "N != 5 | N != ",
                "N != 5 | A.weight < 5",
                "N != 5 | sum(weight) < 5",
                "N != 5 | A => ",
                "N != 5 | N != 5 Z",
                "constraint N != 5 | constraint"
            })
    void changedConstraint(String before, String after) throws Exception {
        String kconfig = write(WITH_VALUES + "\tN != 5\n\tB => Weight < 2.5\n");
        assertTrue(kconfig.contains(before), kconfig);
        FeatureModel back = read(kconfig.replace(before, after));
        List<String> expected = new ArrayList<>(constraintsOf(read(kconfig)));
        expected.remove("N != 5");
        assertEquals(
                expected.stream().sorted().toList(),
                constraintsOf(back).stream().sorted().toList());
        assertTrue(expected.contains("B => Weight < 2.5"));
    }

    /** The features have the same order in the Kconfig file and after the way back. */
    @Test
    void order() throws Exception {
        String uvl =
                "features\n\tCar\n\t\toptional\n\t\t\tZed\n\t\t\tAbe\n\t\t\tMid\n\t\tmandatory\n\t\t\tEng\n\t\t\tBod\n";
        String kconfig = write(uvl);
        assertEquals(
                List.of("Car", "Zed", "Abe", "Mid", "Eng", "Bod"),
                kconfig.lines()
                        .filter(l -> l.startsWith("config "))
                        .map(l -> l.substring(7))
                        .toList());
        FeatureModel back = read(kconfig);
        assertEquals(
                List.of("Zed", "Abe", "Mid", "Eng", "Bod"),
                back.getRootFeature().getChildren().stream()
                        .flatMap(g -> g.getFeatures().stream())
                        .map(Feature::getFeatureName)
                        .toList());
        assertEquals(kconfig, write(back.toString()));
    }

    /** The hash of such a feature never ends, so it cannot be in a set. */
    @Test
    void constraintAtFeatureAboutItself() throws Exception {
        FeatureModel back = read(write("features\n\tCar\n\t\toptional\n\t\t\tA\n\t\t\tB {constraint B => A}\n"));
        assertEquals(List.of("B => A"), constraintsOf(back));
        assertEquals("Car(optional A, B)", tree(back.getRootFeature()));
    }
}
