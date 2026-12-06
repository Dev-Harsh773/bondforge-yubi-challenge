package com.bondforge.core.elasticity;

import com.bondforge.core.pricing.PricingException;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.StringReader;
import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ElasticityTest {

    @Test
    void demandArcElasticityAnchor() {
        List<DemandElasticity.Observation> obs = List.of(
                new DemandElasticity.Observation(10.0, 100.0),
                new DemandElasticity.Observation(12.0, 80.0)
        );
        DemandElasticity.DemandResult res = DemandElasticity.analyze(obs);
        assertEquals(1, res.arcElasticities().size());
        assertEquals(-11.0 / 9.0, res.arcElasticities().get(0).arcElasticity(), 1e-12);
        assertTrue(res.logLogSlope() < 0.0);
        assertEquals(1.0, res.rSquared(), 1e-12);
    }

    @Test
    void demandElasticityFromSampleCsv() throws IOException {
        List<DemandElasticity.Observation> obs = DemandElasticity.loadCsv(
                Path.of("data/sample/demand_observations.csv"));
        DemandElasticity.DemandResult res = DemandElasticity.analyze(obs);
        assertEquals(4, res.arcElasticities().size());
        assertEquals(-11.0 / 9.0, res.arcElasticities().get(0).arcElasticity(), 1e-12);
        assertTrue(res.logLogSlope() < -1.0);
        assertTrue(res.rSquared() > 0.99);
    }

    @Test
    void demandElasticityRejectsInvalidInputs() {
        PricingException tooFew = assertThrows(PricingException.class, () ->
                DemandElasticity.analyze(List.of(new DemandElasticity.Observation(10.0, 100.0))));
        assertEquals("INSUFFICIENT_OBSERVATIONS", tooFew.errorCode());

        PricingException nonPosP = assertThrows(PricingException.class, () ->
                DemandElasticity.analyze(List.of(
                        new DemandElasticity.Observation(0.0, 100.0),
                        new DemandElasticity.Observation(12.0, 80.0))));
        assertEquals("INVALID_ELASTICITY_INPUT", nonPosP.errorCode());

        PricingException negQ = assertThrows(PricingException.class, () ->
                DemandElasticity.analyze(List.of(
                        new DemandElasticity.Observation(10.0, 100.0),
                        new DemandElasticity.Observation(12.0, -5.0))));
        assertEquals("INVALID_ELASTICITY_INPUT", negQ.errorCode());

        PricingException sameP = assertThrows(PricingException.class, () ->
                DemandElasticity.analyze(List.of(
                        new DemandElasticity.Observation(10.0, 100.0),
                        new DemandElasticity.Observation(10.0, 80.0))));
        assertEquals("INVALID_ELASTICITY_INPUT", sameP.errorCode());

        assertThrows(PricingException.class, () ->
                DemandElasticity.loadCsv(new StringReader("price,quantity\nabc,100\n")));
    }

    @Test
    void priceYieldElasticityZeroAndNonZero() {
        PriceYieldElasticity.Result zero = PriceYieldElasticity.compute(4.5, 0.0);
        assertFalse(zero.defined());
        assertEquals("ELASTICITY_UNDEFINED_AT_ZERO_YIELD", zero.warningCode());

        PriceYieldElasticity.Result nonZero = PriceYieldElasticity.compute(4.3760, 0.05);
        assertTrue(nonZero.defined());
        assertEquals(-0.2188, nonZero.value(), 1e-12);
    }
}
