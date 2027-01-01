package de.kit.kastel.travart.kconfig.test;

import static org.junit.jupiter.api.Assertions.assertEquals;

import de.kit.kastel.travart.kconfig.KconfigModelStatistics;
import de.kit.kastel.travart.kconfig.io.KconfigFormat;
import de.kit.kastel.travart.kconfig.io.KconfigModelDeserializer;
import de.kit.kastel.travart.kconfig.model.KconfigModel;
import java.lang.reflect.Proxy;
import java.util.HashMap;
import java.util.Map;
import org.apache.logging.log4j.Logger;
import org.junit.jupiter.api.Test;

class KconfigModelStatisticsTest {

    /** Five symbols and one choice, four dependencies. FOO is used but not declared. */
    private static final String MODEL = """
			config NET
				bool

			config WIFI
				tristate
				depends on NET
				select CRYPTO

			config CRYPTO
				bool

			choice SPEED
				bool
				depends on NET

				config FAST
					bool

				config SLOW
					bool
					depends on FOO

			endchoice

			""";

    private final KconfigModelStatistics statistics = KconfigModelStatistics.getInstance();

    private static KconfigModel read() throws Exception {
        return new KconfigModelDeserializer().deserialize(MODEL, KconfigFormat.getInstance());
    }

    @Test
    void countsDeclaredElements() throws Exception {
        assertEquals(6, statistics.getVariabilityElementsCount(read()));
    }

    @Test
    void countsDependsOnAndSelect() throws Exception {
        assertEquals(4, statistics.getConstraintsCount(read()));
    }

    @Test
    void countsEverySelectStatement() throws Exception {
        KconfigModel model = new KconfigModelDeserializer()
                .deserialize("config A\n\tbool\n\tselect B\n\tselect C if B\n\n", KconfigFormat.getInstance());
        assertEquals(2, statistics.getConstraintsCount(model));
    }

    @Test
    void logsAllStatistics() throws Exception {
        final Map<String, String> values = new HashMap<>();
        final Logger logger = (Logger) Proxy.newProxyInstance(
                getClass().getClassLoader(), new Class<?>[] {Logger.class}, (proxy, method, args) -> {
                    values.put(((String) args[0]).replace(": {}", ""), String.valueOf(args[1]));
                    return null;
                });
        statistics.logModelStatistics(logger, read());
        values.remove("Model Name");
        assertEquals(
                Map.of(
                        "#Elements",
                        "6",
                        "#Boolean symbols",
                        "4",
                        "#Tristate symbols",
                        "1",
                        "#Choices",
                        "1",
                        "#Undeclared symbols",
                        "1",
                        "#Constraints",
                        "4",
                        "#Depends on",
                        "3",
                        "#Select",
                        "1"),
                values);
    }
}
