package com.dts.content_builder.simulation;
public class SimulationBankException extends RuntimeException {
    private final int status;
    private final String code;
    public SimulationBankException(int status, String code, String message) { super(message); this.status = status; this.code = code; }
    public int status() { return status; }
    public String code() { return code; }
    static SimulationBankException invalid(String message) { return new SimulationBankException(400,"SIM-400",message); }
    static SimulationBankException conflict(String message) { return new SimulationBankException(409,"SIM-409",message); }
    static SimulationBankException unavailable() { return new SimulationBankException(503,"SIM-MEDIA-503","Cannot verify simulation resources; bank unchanged"); }
}
