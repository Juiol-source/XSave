package com.xsave.app;
public class Mp4Test {
  public static void main(String[] a) {
    for (String f : a) System.out.println(f + " -> " + Mp4Duration.readMs(f));
  }
}
