package com.example.humanizer.text;

import org.junit.Test;

import static org.junit.Assert.assertEquals;

public class SpokenTextCleanerTest {
    @Test
    public void cleansTheProductExampleExactly() {
        String raw = "嗯，预算这个事，我跟小王周四对一下，哦不，周五下午三点。"
                + "然后那个报价还没确认，先别发给客户，就这两件事。";
        assertEquals("我周五下午三点跟小王对一下预算。报价还没确认，先别发给客户。",
                SpokenTextCleaner.clean(raw));
    }

    @Test
    public void preservesNegationAndCondition() {
        String raw = "如果预算没有确认，就别发给客户；可能明天再看。";
        assertEquals("如果预算没有确认，就别发给客户。可能明天再看。",
                SpokenTextCleaner.clean(raw));
    }

    @Test
    public void doesNotTreatOrdinaryWordsAsCorrections() {
        assertEquals("这个方案不对劲。你觉得对不对？",
                SpokenTextCleaner.clean("这个方案不对劲。你觉得对不对？"));
    }

    @Test
    public void keepsUncertainLanguageWhenNoCorrectionMarkerExists() {
        assertEquals("可能周五下午三点见。",
                SpokenTextCleaner.clean("嗯，可能周五下午三点见。"));
    }

    @Test
    public void isConservativeWithoutPunctuation() {
        String raw = "嗯我周五下午三点跟小王对一下预算可能还没确认";
        assertEquals("我周五下午三点跟小王对一下预算可能还没确认",
                SpokenTextCleaner.clean(raw));
    }

    @Test
    public void removesOnlyExactRepeatedClause() {
        assertEquals("我周末周末不出门。", SpokenTextCleaner.clean("我周末周末不出门。"));
        assertEquals("这个这个方案可以。", SpokenTextCleaner.clean("这个这个方案可以。"));
        assertEquals("我，先看预算。", SpokenTextCleaner.clean("我，我，先看预算。"));
    }

    @Test
    public void emptyInputReturnsEmpty() {
        assertEquals("", SpokenTextCleaner.clean(null));
        assertEquals("", SpokenTextCleaner.clean("   "));
    }

    @Test
    public void preservesRoleReversalInLongTranscript() {
        String raw = "我让小王通知小张。我让小张通知小王。预算暂定三万元。"
                + "先别发给客户。上线前要通知客户。";
        assertEquals("我让小王通知小张。我让小张通知小王。预算暂定三万元。先别发给客户。上线前要通知客户。",
                SpokenTextCleaner.clean(raw));
    }
}
