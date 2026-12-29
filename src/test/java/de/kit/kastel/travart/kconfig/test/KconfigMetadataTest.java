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

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;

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
		String groups = feature.getChildren().stream().map(g -> (g.getCardinality() == null ? g.GROUPTYPE.toString().toLowerCase() : g.getCardinality()) + " "
				+ g.getFeatures().stream().map(KconfigMetadataTest::tree).sorted().collect(Collectors.joining(", ")))
				.sorted().collect(Collectors.joining("; "));
		return feature.getFeatureName() + (groups.isEmpty() ? "" : "(" + groups + ")");
	}

	private static String tree(String uvl) throws Exception {
		return tree(new UVLDeserializer().deserialize(uvl, UVLSerializer.UVL_FORMAT).getRootFeature());
	}

	private static List<String> metadata(String kconfig) {
		return kconfig.lines().map(String::strip).filter(l -> l.startsWith("#")).sorted().toList();
	}

	/** A changed file can have a feature Kconfig-Root, which is not in Kconfig. */
	private static void assertSameConfigurations(String kconfig) throws Exception {
		Set<Set<String>> expected = KconfigConfigurations.of(kconfig);
		Set<String> symbols = kconfig.lines().map(String::strip).filter(l -> l.startsWith("config ")).map(l -> l.substring(7))
				.collect(Collectors.toSet());
		Set<Set<String>> actual = UvlConfigurations.of(read(kconfig));
		assertEquals(expected.size(), actual.size(), kconfig);
		assertEquals(expected, actual.stream().map(c -> c.stream().filter(symbols::contains).collect(Collectors.toSet()))
				.collect(Collectors.toSet()), kconfig);
	}

	@Test
	void commentsAreDirectlyAboveTheElements() throws Exception {
		String kconfig = write(CAR);
		assertEquals(List.of("# travart: [0..1] Radio", "# travart: alternative Engine", "# travart: root"), metadata(kconfig));
		assertTrue(kconfig.startsWith("# travart: root\nconfig Car\n"), kconfig);
		assertTrue(kconfig.contains("# travart: alternative Engine\nchoice\n\tprompt \"ALT_0_Engine\"\n"), kconfig);
	}

	@Test
	void onlyRoundTripUsesMetadata() throws Exception {
		assertEquals(List.of(), metadata(write(CAR, new KconfigModelOneWayTransformer())));
		FeatureModel model = KconfigModuleTest.toUvl(write(CAR), new KconfigModelOneWayTransformer());
		assertEquals("Kconfig-Root", model.getRootFeature().getFeatureName());
		assertTrue(TraVarTUtils.getFeatureMapFromRoot(model.getRootFeature()).containsKey("ALT_0_Engine"));
	}

	/** A model from Kconfig has the root Kconfig-Root, and its choices are not helpers. */
	@Test
	void modelsFromKconfigHaveNoMetadata() throws Exception {
		String kconfig = "choice\n\tprompt \"P\"\n\nconfig A\n\tbool \"A\"\n\nconfig B\n\tbool \"B\"\n\nendchoice\n";
		KconfigModelRoundtripTransformer strategy = new KconfigModelRoundtripTransformer();
		assertEquals(List.of(), metadata(new KconfigModelSerializer().serialize(strategy.transform(read(kconfig)))));
	}

	@ParameterizedTest
	@ValueSource(strings = { "", "constraints\n\tRadio => Gas\n", "constraints\n\tDAB => Gas\n\tFM => Gas\n",
			// The conditions are written at the symbols of the choice, so the choice has a condition too
			"constraints\n\tGas => Radio\n\tElectric => !Radio\n", "constraints\n\tGas => FM\n\tElectric => !FM\n" })
	void structureIsRestored(String constraints) throws Exception {
		FeatureModel back = read(write(CAR + constraints));
		assertEquals(tree(CAR), tree(back.getRootFeature()));
		assertSameConfigurations(write(CAR + constraints));
	}

	/** The constraints decide about some features, so Kconfig needs another structure. The helpers are still removed. */
	@ParameterizedTest
	@ValueSource(strings = { "Gas => Radio\n\tElectric => Radio", "Gas => !Radio\n\tElectric => DAB | FM", "!DAB & !FM", "!Radio" })
	void noHelperIsLeft(String constraints) throws Exception {
		String kconfig = write(CAR + "constraints\n\t" + constraints + "\n");
		assertEquals(Set.of("Car", "Engine", "Gas", "Electric", "Radio", "DAB", "FM"),
				TraVarTUtils.getFeatureMapFromRoot(read(kconfig).getRootFeature()).keySet());
		assertSameConfigurations(kconfig);
	}

	@Test
	void severalGroupsOfOneFeature() throws Exception {
		String uvl = "features\n\tR\n\t\talternative\n\t\t\tA\n\t\t\tB\n\t\talternative\n\t\t\tC\n\t\t\tD\n\t\t[0..1]\n\t\t\tE\n\t\t\tF\n";
		assertEquals(tree(uvl), tree(read(write(uvl)).getRootFeature()));
	}

	private static String group(String cardinality, String constraints) {
		return "features\n\tCar\n\t\toptional\n\t\t\tRadio\n\t\t\t\t" + cardinality + "\n\t\t\t\t\tDAB\n\t\t\t\t\tFM\n\t\t\t\t\tAM\n\t\t\tEco\n"
				+ (constraints.isEmpty() ? "" : "constraints\n\t" + constraints + "\n");
	}

	/** Every symbol of the group has the comment. */
	@Test
	void symbolsOfAnOrGroup() throws Exception {
		String kconfig = write(group("or", ""));
		assertEquals(List.of("# travart: or Radio", "# travart: or Radio", "# travart: or Radio", "# travart: root"), metadata(kconfig));
		assertTrue(kconfig.contains("# travart: or Radio\nconfig FM\n"), kconfig);
	}

	@ParameterizedTest
	@ValueSource(strings = { "or", "[1..2]", "[2..3]", "[2..2]", "[3..3]", "[0..2]", "[0..3]" })
	void groupIsRestored(String cardinality) throws Exception {
		for (String constraints : List.of("", "Eco => !FM", "DAB => Eco", "AM & Eco => FM", "Eco | FM")) {
			String uvl = group(cardinality, constraints);
			String kconfig = write(uvl);
			assertEquals(tree(uvl), tree(read(kconfig).getRootFeature()), kconfig);
			assertSameConfigurations(kconfig);
			// Transforming it again keeps the configurations too
			String again = new KconfigModelSerializer().serialize(new KconfigModelRoundtripTransformer().transform(read(kconfig)));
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
		String uvl = "features\n\tR\n\t\tor\n\t\t\tA\n\t\t\tB\n\t\tor\n\t\t\tC\n\t\t\tD\n\t\t[1..2]\n\t\t\tE\n\t\t\tF\n\t\t\tG\n";
		String kconfig = write(uvl);
		assertEquals(List.of("# travart: [1..2] R", "# travart: [1..2] R", "# travart: [1..2] R", "# travart: or R", "# travart: or R",
				"# travart: or R 2", "# travart: or R 2", "# travart: root"), metadata(kconfig));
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
				Arguments.of(dab, "config DAB\n"), Arguments.of("# travart: or Radio\nconfig AM\n", "config AM\n"),
				Arguments.of(dab, "# travart: [1..2] Radio\nconfig DAB\n"), Arguments.of(dab, "# travart: or Eco\nconfig DAB\n"),
				Arguments.of(dab, "# travart: or Radio 2\nconfig DAB\n"),
				// The comment is not valid
				Arguments.of(dab, "# travart: alternative Radio\nconfig DAB\n"), Arguments.of(dab, "# travart: or Radio x\nconfig DAB\n"),
				Arguments.of(dab, "# travart: [3..1] Radio\nconfig DAB\n"), Arguments.of(dab, "# travart: or\nconfig DAB\n"));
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
		assertEquals("Car(optional Eco, Radio(optional New; or AM, DAB, FM))", tree(read(kconfig).getRootFeature()));
		assertSameConfigurations(kconfig);
	}

	@Test
	void namesThatAreNotValidInKconfig() throws Exception {
		String kconfig = write("features\n\t\"My root\"\n\t\tmandatory\n\t\t\t\"A+\"\n\t\t\t\talternative\n\t\t\t\t\tB\n\t\t\t\t\tC\n");
		assertEquals(List.of("# travart: alternative A_", "# travart: root"), metadata(kconfig));
		assertEquals("My_root(mandatory A_(alternative B, C))", tree(read(kconfig).getRootFeature()));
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
	@CsvSource(delimiter = '|', value = {
			// The choice can be empty now
			"prompt \"ALT_0_Engine\" | prompt \"ALT_0_Engine\"\\n\\toptional",
			// The metadata has the wrong feature or is not valid
			"alternative Engine | alternative Radio", "alternative Engine | alternative", "alternative Engine | something else",
			// The choice does not depend on the feature anymore, or on another one too
			"depends on Engine | depends on Radio", "depends on Engine | depends on Engine && Radio",
			// Not every symbol depends on the root anymore, or there is no root
			"config Radio\\n\\tbool \"Radio\"\\n\\tdepends on Car | config Radio\\n\\tbool \"Radio\"",
			"# travart: root | #", "bool\\n\\tdefault y | bool \"Text\"" })
	void changedFile(String before, String after) throws Exception {
		String kconfig = write(CAR);
		String changed = kconfig.replace(before.replace("\\n", "\n").replace("\\t", "\t"), after.replace("\\n", "\n").replace("\\t", "\t"));
		assertFalse(changed.equals(kconfig), kconfig);
		assertSameConfigurations(changed);
	}

	@Test
	void newSymbolsAndChoicesAreKept() throws Exception {
		String kconfig = write(CAR) + "config New\n\tbool \"New\"\n\tdepends on Car\n\n"
				+ "choice\n\tprompt \"Color\"\n\tdepends on Car\n\nconfig Red\n\tbool \"Red\"\n\nconfig Blue\n\tbool \"Blue\"\n\nendchoice\n";
		assertSameConfigurations(kconfig);
		assertEquals("Car(mandatory Color(alternative Blue, Red), Engine(alternative Electric, Gas); optional New, Radio([0..1] DAB, FM))",
				tree(read(kconfig).getRootFeature()));
	}

	/** The choice for the first group must not get the name of the feature ALT_0_Car. */
	@Test
	void helperThatIsStillInTheModelHasItsOwnName() throws Exception {
		String uvl = "features\n\tCar\n\t\talternative\n\t\t\tA\n\t\t\tB\n\t\tmandatory\n\t\t\tALT_0_Car\n\t\t\t\talternative\n\t\t\t\t\tC\n\t\t\t\t\tD\n";
		assertEquals(tree(uvl), tree(read(write(uvl)).getRootFeature()));
		assertSameConfigurations(write(uvl));
	}

	/** Metadata is only a comment, so a wrong one must not stop the transformation. */
	@ParameterizedTest
	@ValueSource(strings = { "# travart: root\n", "# travart: alternative X\n# travart: root\n", "# travart:\n", "#travart: root\n" })
	void metadataAtTheWrongPlace(String comment) throws Exception {
		String file = "config A\n\tbool \"A\"\n\nconfig B\n\tbool \"B\"\n\n";
		for (String kconfig : List.of(comment + file, file + comment, comment + "menu \"M\"\n\n" + file + "endmenu\n",
				file.replace("\tbool \"A\"", comment + "\tbool \"A\""))) {
			assertSameConfigurations(kconfig.replace("#travart", "# travart"));
			assertEquals("Kconfig-Root", read(kconfig).getRootFeature().getFeatureName());
		}
	}
}
