package com.printcalculator.dto;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record AdminOrderTrackingUpdateRequest(
        @NotNull @Size(max = 64)
        @Pattern(regexp = " *(?:[A-Za-z0-9]+(?:[. ]+[A-Za-z0-9]+)*)? *")
        String trackingNumber
) {}
