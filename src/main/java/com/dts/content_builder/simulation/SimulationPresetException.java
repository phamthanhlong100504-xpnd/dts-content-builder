package com.dts.content_builder.simulation;

public final class SimulationPresetException extends RuntimeException {
    private final int status;private final String code;
    SimulationPresetException(int status,String code,String message){super(message);this.status=status;this.code=code;}
    public int status(){return status;}public String code(){return code;}
    static SimulationPresetException invalid(String message){return new SimulationPresetException(400,"SIM-PRESET-400",message);}
    static SimulationPresetException conflict(String message){return new SimulationPresetException(409,"SIM-PRESET-409",message);}
    static SimulationPresetException missing(){return new SimulationPresetException(404,"SIM-PRESET-404","Simulation preset version is not available");}
    static SimulationPresetException unavailable(){return new SimulationPresetException(503,"SIM-PRESET-503","Simulation preset resources are unavailable; reconcile state before retrying a write");}
}
