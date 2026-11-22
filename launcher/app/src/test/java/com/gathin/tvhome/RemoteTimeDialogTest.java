package com.gathin.tvhome;
import org.junit.Test;
import static org.junit.Assert.*;
public class RemoteTimeDialogTest {
    @Test public void digitWrappingKeepsHoursAndMinutesValid() {
        assertArrayEquals(new int[]{2,0,5,9}, RemoteTimeDialog.adjust(new int[]{2,3,5,9},1,1));
        assertArrayEquals(new int[]{2,3,0,0}, RemoteTimeDialog.adjust(new int[]{1,9,0,0},0,1));
        assertArrayEquals(new int[]{0,0,5,0}, RemoteTimeDialog.adjust(new int[]{0,0,0,0},2,-1));
        assertArrayEquals(new int[]{0,0,0,9}, RemoteTimeDialog.adjust(new int[]{0,0,0,0},3,-1));
    }
    @Test public void doesNotMutateThePreviousValue() {
        int[] before = {1,8,3,0};
        RemoteTimeDialog.adjust(before,3,1);
        assertArrayEquals(new int[]{1,8,3,0},before);
    }
}
