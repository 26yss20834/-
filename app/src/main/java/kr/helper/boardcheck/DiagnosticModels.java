package kr.helper.boardcheck;

import android.graphics.Color;
import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

public final class DiagnosticModels {

    private DiagnosticModels() {}

    public enum StatusLevel {
        NORMAL("[정상]", 0xFF1a7f37, false, "normal"),
        PROBLEM("[문제]", 0xFFcf222e, true, "problem"),
        CHECK("[확인]", 0xFF9a6700, false, "check"),
        INFO("[참고]", 0xFF57606a, false, "info");

        public final String tag;
        public final int color;
        public final boolean bold;
        public final String jsonKey;

        StatusLevel(String tag, int color, boolean bold, String jsonKey) {
            this.tag = tag;
            this.color = color;
            this.bold = bold;
            this.jsonKey = jsonKey;
        }
    }

    public static final class DiagnosticItem {
        public final StatusLevel status;
        public final String summary;
        public final String fact;
        public final String inference;
        public final String problemKey;

        public DiagnosticItem(
                StatusLevel status,
                String summary,
                String fact,
                String inference,
                String problemKey) {
            this.status = status;
            this.summary = summary != null ? summary : "";
            this.fact = fact != null ? fact : "";
            this.inference = inference != null ? inference : "";
            this.problemKey = problemKey != null ? problemKey : "";
        }
    }

    public static final class DiagnosticSection {
        public final String id;
        public final String title;
        public final List<DiagnosticItem> items;

        public DiagnosticSection(String id, String title, List<DiagnosticItem> items) {
            this.id = id;
            this.title = title;
            this.items = Collections.unmodifiableList(new ArrayList<>(items));
        }
    }

    public static final class CauseCandidate {
        public final String name;
        public final String likelihood; // "높음", "중간", "낮음"
        public final String reason;

        public CauseCandidate(String name, String likelihood, String reason) {
            this.name = name;
            this.likelihood = likelihood;
            this.reason = reason;
        }
    }

    public static final class DiagnosticReport {
        public final String deviceName;
        public final long checkedAtMs;
        public final List<DiagnosticSection> sections;
        public final List<CauseCandidate> causeCandidates;
        public final List<String> cannotVerify;
        public final List<String> nextChecks;
        public final List<String> problemKeys;
        public final int normalCount;
        public final int problemCount;
        public final int checkCount;
        public final int infoCount;

        public DiagnosticReport(
                String deviceName,
                long checkedAtMs,
                List<DiagnosticSection> sections,
                List<CauseCandidate> causeCandidates,
                List<String> cannotVerify,
                List<String> nextChecks,
                List<String> problemKeys) {
            this.deviceName = deviceName;
            this.checkedAtMs = checkedAtMs;
            this.sections = Collections.unmodifiableList(new ArrayList<>(sections));
            this.causeCandidates = Collections.unmodifiableList(new ArrayList<>(causeCandidates));
            this.cannotVerify = Collections.unmodifiableList(new ArrayList<>(cannotVerify));
            this.nextChecks = Collections.unmodifiableList(new ArrayList<>(nextChecks));
            this.problemKeys = Collections.unmodifiableList(new ArrayList<>(problemKeys));

            int n = 0;
            int p = 0;
            int c = 0;
            int i = 0;
            for (DiagnosticSection section : this.sections) {
                for (DiagnosticItem item : section.items) {
                    if (item.status == StatusLevel.NORMAL) {
                        n++;
                    } else if (item.status == StatusLevel.PROBLEM) {
                        p++;
                    } else if (item.status == StatusLevel.CHECK) {
                        c++;
                    } else {
                        i++;
                    }
                }
            }
            this.normalCount = n;
            this.problemCount = p;
            this.checkCount = c;
            this.infoCount = i;
        }

        public String toPlainText() {
            StringBuilder sb = new StringBuilder();
            SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.KOREA);
            sb.append("칠판 점검 결과 (").append(sdf.format(new Date(checkedAtMs))).append(")\n");
            sb.append("기기: ").append(deviceName).append("\n");
            sb.append("요약: 문제 ").append(problemCount)
                    .append("건 / 확인 ").append(checkCount)
                    .append("건 / 정상 ").append(normalCount)
                    .append("건 / 참고 ").append(infoCount).append("건\n\n");

            for (DiagnosticSection section : sections) {
                sb.append("■ ").append(section.title).append("\n");
                for (DiagnosticItem item : section.items) {
                    sb.append("  ").append(item.status.tag).append(" ").append(item.summary).append("\n");
                    if (!item.fact.isEmpty()) {
                        sb.append("      사실: ").append(item.fact).append("\n");
                    }
                    if (!item.inference.isEmpty()) {
                        sb.append("      추정: ").append(item.inference).append("\n");
                    }
                }
                sb.append("\n");
            }

            sb.append("■ 원인 후보 (가능성 순, 추정이에요)\n");
            if (causeCandidates.isEmpty()) {
                sb.append("  • 칠판 내부 점검에서는 뚜렷한 이상 후보가 발견되지 않았어요.\n");
            } else {
                for (CauseCandidate candidate : causeCandidates) {
                    sb.append("  • ").append(candidate.name)
                            .append(" [가능성 ").append(candidate.likelihood).append("]\n");
                    sb.append("      근거: ").append(candidate.reason).append("\n");
                }
            }
            sb.append("\n");

            sb.append("■ 확인 불가 (이 앱이 볼 수 없는 것)\n");
            for (String item : cannotVerify) {
                sb.append("  • ").append(item).append("\n");
            }
            sb.append("\n");

            sb.append("■ 다음에 해볼 확인\n");
            for (String item : nextChecks) {
                sb.append("  • ").append(item).append("\n");
            }
            return sb.toString();
        }

        public CharSequence toSpannable() {
            SpannableStringBuilder ssb = new SpannableStringBuilder();
            int headerColor = Color.parseColor("#1B365D");
            int detailColor = Color.parseColor("#6e7781");
            int summaryColor = Color.parseColor("#24292f");
            int problemColor = StatusLevel.PROBLEM.color;
            int checkColor = StatusLevel.CHECK.color;
            int infoColor = StatusLevel.INFO.color;

            SimpleDateFormat sdf = new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.KOREA);
            appendStyled(ssb, "칠판 점검 결과 (" + sdf.format(new Date(checkedAtMs)) + ")\n", headerColor, true, 1.08f);
            appendStyled(ssb, "기기: " + deviceName + "\n", infoColor, false, 1.0f);
            appendStyled(ssb, "요약: ", summaryColor, true, 1.0f);
            appendStyled(ssb, "문제 " + problemCount + "건", problemCount > 0 ? problemColor : infoColor, problemCount > 0, 1.0f);
            appendStyled(ssb, " / ", infoColor, false, 1.0f);
            appendStyled(ssb, "확인 " + checkCount + "건", checkCount > 0 ? checkColor : infoColor, checkCount > 0, 1.0f);
            appendStyled(ssb, " / ", infoColor, false, 1.0f);
            appendStyled(ssb, "정상 " + normalCount + "건", StatusLevel.NORMAL.color, false, 1.0f);
            appendStyled(ssb, " / ", infoColor, false, 1.0f);
            appendStyled(ssb, "참고 " + infoCount + "건\n\n", infoColor, false, 1.0f);

            for (DiagnosticSection section : sections) {
                appendStyled(ssb, "■ " + section.title + "\n", headerColor, true, 1.06f);
                for (DiagnosticItem item : section.items) {
                    appendStyled(ssb, "  " + item.status.tag + " ", item.status.color, item.status.bold, 1.0f);
                    appendStyled(ssb, item.summary + "\n",
                            item.status == StatusLevel.PROBLEM ? item.status.color : summaryColor,
                            item.status.bold, 1.0f);
                    if (!item.fact.isEmpty()) {
                        appendStyled(ssb, "      사실: " + item.fact + "\n", detailColor, false, 0.95f);
                    }
                    if (!item.inference.isEmpty()) {
                        appendStyled(ssb, "      추정: " + item.inference + "\n", detailColor, false, 0.95f);
                    }
                }
                ssb.append("\n");
            }

            appendStyled(ssb, "■ 원인 후보 (가능성 순, 추정이에요)\n", headerColor, true, 1.06f);
            if (causeCandidates.isEmpty()) {
                appendStyled(ssb, "  • 칠판 내부 점검에서는 뚜렷한 이상 후보가 발견되지 않았어요.\n", infoColor, false, 1.0f);
            } else {
                for (CauseCandidate candidate : causeCandidates) {
                    int badgeColor = infoColor;
                    boolean boldBadge = false;
                    if ("높음".equals(candidate.likelihood)) {
                        badgeColor = problemColor;
                        boldBadge = true;
                    } else if ("중간".equals(candidate.likelihood)) {
                        badgeColor = checkColor;
                        boldBadge = true;
                    }
                    appendStyled(ssb, "  • " + candidate.name + " ", summaryColor, true, 1.0f);
                    appendStyled(ssb, "[가능성 " + candidate.likelihood + "]\n", badgeColor, boldBadge, 1.0f);
                    appendStyled(ssb, "      근거: " + candidate.reason + "\n", detailColor, false, 0.95f);
                }
            }
            ssb.append("\n");

            appendStyled(ssb, "■ 확인 불가 (이 앱이 볼 수 없는 것)\n", headerColor, true, 1.06f);
            for (String item : cannotVerify) {
                appendStyled(ssb, "  • " + item + "\n", detailColor, false, 0.98f);
            }
            ssb.append("\n");

            appendStyled(ssb, "■ 다음에 해볼 확인\n", headerColor, true, 1.06f);
            for (String item : nextChecks) {
                appendStyled(ssb, "  • " + item + "\n", summaryColor, false, 0.98f);
            }

            return ssb;
        }

        private static void appendStyled(
                SpannableStringBuilder ssb,
                String text,
                int color,
                boolean bold,
                float sizeMultiplier) {
            int start = ssb.length();
            ssb.append(text);
            int end = ssb.length();
            ssb.setSpan(new ForegroundColorSpan(color), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            if (bold) {
                ssb.setSpan(new StyleSpan(Typeface.BOLD), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (Math.abs(sizeMultiplier - 1.0f) > 0.01f) {
                ssb.setSpan(new RelativeSizeSpan(sizeMultiplier), start, end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
        }
    }
}
