package kr.helper.boardcheck;

import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.Map;

import kr.helper.boardcheck.DiagnosticModels.CauseCandidate;
import kr.helper.boardcheck.DiagnosticModels.DiagnosticItem;
import kr.helper.boardcheck.DiagnosticModels.DiagnosticReport;
import kr.helper.boardcheck.DiagnosticModels.DiagnosticSection;
import kr.helper.boardcheck.DiagnosticModels.StatusLevel;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

public class BoardCheckUnitTest {

    @Test
    public void jsonEscapeHandlesSpecialAndControlChars() {
        String input = "칠판 \"테스트\" \\경로\n둘째줄\t탭\u0007벨";
        String escaped = JsonBuilder.escape(input);
        assertEquals("칠판 \\\"테스트\\\" \\\\경로\\n둘째줄\\t탭\\u0007벨", escaped);
    }

    @Test
    public void rateLimiterBlocksOnFifthConsecutiveFailureForOneMinute() {
        PcLinkServer.AuthRateLimiter limiter = new PcLinkServer.AuthRateLimiter();
        String ip = "192.168.0.10";
        long t0 = 1_000_000L;

        assertFalse(limiter.isBlocked(ip, t0));
        assertFalse(limiter.recordFailure(ip, t0 + 100));
        assertFalse(limiter.recordFailure(ip, t0 + 200));
        assertFalse(limiter.recordFailure(ip, t0 + 300));
        assertFalse(limiter.recordFailure(ip, t0 + 400));
        // 5th consecutive failure triggers 1-minute block
        assertTrue(limiter.recordFailure(ip, t0 + 500));
        assertTrue(limiter.isBlocked(ip, t0 + 30_000L));
        // Unblocked after 60 seconds
        assertFalse(limiter.isBlocked(ip, t0 + 60_500L));
    }

    @Test
    public void rateLimiterResetsOnSuccess() {
        PcLinkServer.AuthRateLimiter limiter = new PcLinkServer.AuthRateLimiter();
        String ip = "192.168.0.11";
        long t0 = 2_000_000L;

        assertFalse(limiter.recordFailure(ip, t0));
        assertFalse(limiter.recordFailure(ip, t0 + 10));
        assertFalse(limiter.recordFailure(ip, t0 + 20));
        limiter.recordSuccess(ip);
        assertFalse(limiter.recordFailure(ip, t0 + 30));
        assertFalse(limiter.isBlocked(ip, t0 + 40));
    }

    @Test
    public void queryParamDecodingPreservesKoreanMessage() {
        Map<String, String> params = PcLinkServer.parseQueryParams(
                "code=123456&name=show&msg=%EC%86%8C%EB%A6%AC+%ED%99%95%EC%9D%B8%EC%A4%91");
        assertEquals("123456", params.get("code"));
        assertEquals("show", params.get("name"));
        assertEquals("소리 확인중", params.get("msg"));
    }

    @Test
    public void statusJsonIncludesAllRequiredFields() {
        DiagnosticItem item = new DiagnosticItem(
                StatusLevel.PROBLEM,
                "미디어 음소거가 켜져 있어요.",
                "음소거: 켜짐",
                "소리가 안 날 가능성이 있어요.",
                "sound_muted");
        DiagnosticSection section = new DiagnosticSection("sound", "소리", Collections.singletonList(item));
        DiagnosticReport report = new DiagnosticReport(
                "TestBoard",
                1_700_000_000_000L,
                Collections.singletonList(section),
                Collections.singletonList(new CauseCandidate("음소거 켜짐", "높음", "음소거가 켜져 있음")),
                Collections.singletonList("칠판 입력 소스"),
                Collections.singletonList("테스트음 재생"),
                Collections.singletonList("sound_muted")
        );

        String json = JsonBuilder.statusJson(report);
        assertTrue(json.contains("\"problemKeys\":[\"sound_muted\"]"));
        assertTrue(json.contains("\"causeCandidates\":[{"));
        assertTrue(json.contains("\"cannotVerify\":[\"칠판 입력 소스\"]"));
        assertTrue(json.contains("\"nextChecks\":[\"테스트음 재생\"]"));
        assertTrue(json.contains("\"reportText\":"));
    }
}
