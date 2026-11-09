package com.dts.content_builder.guide;

public final class GuideException extends RuntimeException {
    private final int status;
    private final String code;
    public GuideException(int status, String code, String message) { super(message); this.status=status; this.code=code; }
    public int status() { return status; }
    public String code() { return code; }
    public static GuideException invalid(String message) { return new GuideException(400,"GUIDE-400",message); }
    public static GuideException conflict() { return new GuideException(409,"GUIDE-409","The guide changed. Reload the latest revision before saving or publishing."); }
    public static GuideException unavailable() { return new GuideException(503,"GUIDE-503","Published simulation bank is not available"); }
}
