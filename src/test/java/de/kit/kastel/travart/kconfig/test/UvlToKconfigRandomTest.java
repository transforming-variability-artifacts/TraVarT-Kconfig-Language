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
import static org.junit.jupiter.api.Assertions.assertTimeout;
import static org.junit.jupiter.api.Assertions.assertTrue;

import at.jku.cps.travart.core.common.IModelTransformer;
import at.jku.cps.travart.core.helpers.TraVarTUtils;
import at.jku.cps.travart.core.io.UVLDeserializer;
import at.jku.cps.travart.core.io.UVLSerializer;
import de.kit.kastel.travart.kconfig.io.KconfigModelSerializer;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import de.kit.kastel.travart.kconfig.transformation.oneway.KconfigModelOneWayTransformer;
import de.kit.kastel.travart.kconfig.transformation.roundtrip.KconfigModelRoundtripTransformer;
import de.vill.model.FeatureModel;
import java.io.File;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Checks the transformation with random data:
 * <ul>
 * <li>all configurations of small random models</li>
 * <li>random configurations of the large set of UVL models</li>
 * </ul>
 */
class UvlToKconfigRandomTest {

    private static final int CONFIGURATIONS_PER_MODEL = 6;

    private static final int NUMBER_OF_SMALL_MODELS = 1000;

    private static final int MAX_FEATURES = 9;

    /**
     * These models have no valid configuration at all. Kconfig always has one, so they
     * cannot be correct.
     */
    private static final int KNOWN_WRONG_MODELS = 8;

    private static boolean isCorrect(File file) throws Exception {
        FeatureModel model = new UVLDeserializer().deserializeFromFile(file);
        Collection<Set<String>> configurations;
        Map<String, String> uvlNames = new HashMap<>();
        try {
            KconfigModel result = new KconfigModelOneWayTransformer().transform(model);
            for (String name : model.getFeatureMap().keySet()) {
                // A name that is still missing is a word of the Kconfig language
                String valid = name.replaceAll("\\W", "_");
                uvlNames.put(result.getNodeNames().contains(valid) ? valid : valid + "_", name);
            }
            String kconfig = new KconfigModelSerializer().serialize(result);
            configurations = KconfigConfigurations.random(
                    kconfig, CONFIGURATIONS_PER_MODEL, new Random(file.getName().hashCode()));
        } catch (IllegalStateException | IllegalArgumentException e) {
            return false; // Dependency loop, found by the plugin or by the test
        }
        return configurations.stream()
                .map(c -> c.stream().map(n -> uvlNames.getOrDefault(n, n)).collect(Collectors.toSet()))
                .allMatch(c -> UvlConfigurations.isValid(model, c));
    }

    /** Adds a feature with up to two random groups. */
    private static void addFeature(StringBuilder uvl, int depth, List<String> names, Random random) {
        String indent = "\t".repeat(2 * depth + 1);
        String name = "F" + names.size();
        names.add(name);
        uvl.append(indent).append(name).append('\n');
        for (int g = depth == 0 ? 1 : 0; g <= random.nextInt(3) && depth < 3; g++) {
            String group = List.of("optional", "mandatory", "alternative", "or", "[0..1]")
                    .get(random.nextInt(5));
            uvl.append(indent).append('\t').append(group).append('\n');
            for (int i = 0; i < 2 && names.size() < MAX_FEATURES; i++) {
                addFeature(uvl, depth + 1, names, random);
            }
        }
    }

    private static String randomConstraint(List<String> names, Random random) {
        String[] features = Stream.generate(() -> names.get(1 + random.nextInt(names.size() - 1)))
                .distinct()
                .limit(3)
                .toArray(String[]::new);
        String form = List.of(
                        "%s => %s",
                        "%s => !%s",
                        "%s | %s",
                        "!%s => %s",
                        "%s <=> %s",
                        "%s <=> %s | %s",
                        "%s => %s | %s",
                        "%s & %s => %s",
                        "%s | %s | !%s",
                        "%s => (%s <=> %s)")
                .get(random.nextInt(10));
        return form.formatted((Object[]) features);
    }

    private static FeatureModel read(String uvl) throws Exception {
        return new UVLDeserializer().deserialize(uvl, UVLSerializer.UVL_FORMAT);
    }

    /** Compares all configurations, so the models are small. Also transforms the Kconfig file back. */
    @Test
    void smallModelsHaveTheSameConfigurations() throws Exception {
        Random random = new Random(1);
        for (int i = 0; i < NUMBER_OF_SMALL_MODELS; i++) {
            StringBuilder uvl = new StringBuilder("features\n");
            List<String> names = new ArrayList<>();
            while (names.size() < 4) {
                uvl.setLength("features\n".length());
                names.clear();
                addFeature(uvl, 0, names, random);
            }
            uvl.append("constraints\n");
            for (int c = 0; c <= random.nextInt(4); c++) {
                uvl.append('\t').append(randomConstraint(names, random)).append('\n');
            }
            // Empty groups are not valid
            String text = uvl.toString()
                    .replaceAll("(?m)^\t+(optional|mandatory|alternative|or|\\[0\\.\\.1])\\n(?!\t+F)", "");
            Set<Set<String>> expected = UvlConfigurations.of(read(text));
            if (expected.isEmpty()) {
                continue; // Kconfig always has a configuration
            }
            for (IModelTransformer<KconfigModel> strategy :
                    List.of(new KconfigModelOneWayTransformer(), new KconfigModelRoundtripTransformer())) {
                String kconfig = new KconfigModelSerializer().serialize(strategy.transform(read(text)));
                assertEquals(expected, KconfigConfigurations.of(kconfig), () -> text + "\n" + kconfig);
                // The way back can add features, but no configurations
                FeatureModel back = KconfigModuleTest.toUvl(kconfig, strategy);
                Set<Set<String>> actual = UvlConfigurations.of(back);
                assertEquals(expected.size(), actual.size(), () -> text + "\n" + kconfig);
                assertEquals(
                        expected,
                        actual.stream()
                                .map(c -> c.stream().filter(names::contains).collect(Collectors.toSet()))
                                .collect(Collectors.toSet()),
                        () -> text + "\n" + kconfig);
                if (strategy instanceof KconfigModelRoundtripTransformer) {
                    // No helper is left, and the result can be transformed again
                    assertEquals(
                            Set.copyOf(names),
                            TraVarTUtils.getFeatureMapFromRoot(back.getRootFeature())
                                    .keySet(),
                            () -> text + "\n" + kconfig);
                    String again = new KconfigModelSerializer().serialize(strategy.transform(back));
                    assertEquals(expected, KconfigConfigurations.of(again), () -> text + "\n" + again);
                }
            }
        }
    }

    /** Far more constraints than in real models: the result is not exact, but it must be there after a short time. */
    @Test
    void veryManyConstraintsAreStillWritten() throws Exception {
        Random random = new Random(1);
        List<String> names = IntStream.range(0, 60).mapToObj(i -> "F" + i).toList();
        StringBuilder uvl = new StringBuilder("features\n\tF0\n\t\toptional\n");
        names.stream().skip(1).forEach(n -> uvl.append("\t\t\t").append(n).append('\n'));
        uvl.append("constraints\n");
        for (int i = 0; i < 150; i++) {
            // F1 to F59 can all be selected, so there is a valid configuration
            String[] features =
                    random.ints(1, 60).distinct().limit(3).mapToObj(names::get).toArray(String[]::new);
            uvl.append('\t')
                    .append((i % 2 == 0 ? "!%s | %s | %s" : "!%s | !%s | %s").formatted((Object[]) features))
                    .append('\n');
        }
        FeatureModel model = new UVLDeserializer().deserialize(uvl.toString(), UVLSerializer.UVL_FORMAT);
        String kconfig = assertTimeout(
                Duration.ofSeconds(30),
                () -> new KconfigModelSerializer().serialize(new KconfigModelOneWayTransformer().transform(model)));
        names.forEach(n -> assertTrue(kconfig.contains("config " + n + "\n")));
    }

    @Test
    void randomConfigurationsAreValidInUvl() throws Exception {
        List<File> files = Stream.of(new File(getClass().getResource("/uvl2kc").toURI()).listFiles())
                .filter(f -> f.getName().endsWith(".uvl"))
                .sorted(Comparator.comparing(File::getName))
                .toList();
        List<String> wrong = new ArrayList<>();
        for (File file : files) {
            if (!isCorrect(file)) {
                wrong.add(file.getName());
            }
        }
        assertEquals(
                KNOWN_WRONG_MODELS,
                wrong.size(),
                () -> wrong.size() + " of " + files.size() + " models are wrong: " + wrong);
    }
}
