package com.opstalk.simulator.burst;

/** POST /simulator/bursts 202 응답 */
public record BurstAccepted(String burstId, int count) {}
