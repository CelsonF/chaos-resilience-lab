package com.chaoslab.lab.report;

import java.time.OffsetDateTime;
import java.util.List;

import com.chaoslab.lab.LabProperties;
import com.chaoslab.lab.cost.CapacitySettings;
import com.chaoslab.lab.cost.PricingProfile;

public record LabReport(
        OffsetDateTime generatedAt,
        String environment,
        LabProperties.Load load,
        LabProperties.Slo slo,
        CapacitySettings capacity,
        List<PricingProfile> providers,
        List<RunReport> runs) {
}
