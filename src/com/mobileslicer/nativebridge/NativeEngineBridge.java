package com.mobileslicer.nativebridge;

public final class NativeEngineBridge {
  static {
    System.loadLibrary("orca_engine");
  }

  public static native void nativeConfigureRuntimePaths(String resources, String temp);

  public static native long nativeCreateEngine();

  public static native void nativeDestroyEngine(long handle);

  public static native boolean nativeExtractModelMeshToStl(
      long handle, String input, String output);

  public static native boolean nativeLoadModel(long handle, String path);

  public static native boolean nativeSetConfigJson(long handle, String config);

  public static native boolean nativeAddSliceThumbnailRgba(
      long handle, int width, int height, String format, String role, byte[] rgba);

  public static native boolean nativeSlice(long handle);

  public static native boolean nativeWriteGcodeToFile(long handle, String output);

  public static native String nativeGetGcodeSummary(long handle);

  public static native String nativeGetLastError(long handle);
}
