package com.printcalculator.event;

import java.util.UUID;

public record OrderTrackingChangedEvent(UUID orderId) {}
