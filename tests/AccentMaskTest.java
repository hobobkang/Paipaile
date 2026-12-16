package com.kang.metronome;
public class AccentMaskTest {
    static int n = 0;
    static void eq(Object a, Object b, String msg) {
        n++;
        if (!String.valueOf(a).equals(String.valueOf(b)))
            throw new AssertionError(msg + ": " + a + " != " + b);
    }
    public static void main(String[] args) {
        // legacy compatibility: accent on -> first beat only; off -> none
        eq(AccentMask.defaultMask(true), 1, "legacy on");
        eq(AccentMask.defaultMask(false), 0, "legacy off");
        eq(AccentMask.isAccent(1, 0), true, "first accent");
        eq(AccentMask.isAccent(1, 1), false, "second not");
        // multi-select toggle on/off
        int m = 1;
        m = AccentMask.toggle(m, 2); // beats 1 and 3
        eq(m, 5, "multi");
        eq(AccentMask.isAccent(m, 2), true, "third accent");
        m = AccentMask.toggle(m, 0); // remove first, keep third
        eq(m, 4, "toggle off first");
        m = AccentMask.toggle(m, 2);
        eq(m, 0, "all off allowed");
        // out of range ignored / sanitized
        eq(AccentMask.toggle(1, 6), 1, "beat6 ignored");
        eq(AccentMask.toggle(1, -1), 1, "neg ignored");
        eq(AccentMask.sanitize(0xFF), 63, "sanitize");
        eq(AccentMask.isAccent(63, 5), true, "sixth");
        // labels respect time signature
        eq(AccentMask.label(5, 4), "第1、3拍", "label multi");
        eq(AccentMask.label(0, 4), "無", "label none");
        eq(AccentMask.label(32, 4), "無", "label beyond beats hidden");
        eq(AccentMask.label(32, 6), "第6拍", "label sixth");
        eq(AccentMask.label(1, 2), "第1拍", "label first");
        System.out.println("AccentMaskTest " + n + " passed");
    }
}
