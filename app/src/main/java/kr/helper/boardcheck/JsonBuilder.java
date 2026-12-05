package kr.helper.boardcheck;

import kr.helper.boardcheck.DiagnosticModels.CauseCandidate;
import kr.helper.boardcheck.DiagnosticModels.DiagnosticItem;
import kr.helper.boardcheck.DiagnosticModels.DiagnosticReport;
import kr.helper.boardcheck.DiagnosticModels.DiagnosticSection;

public final class JsonBuilder {

    private JsonBuilder() {}

    public static String escape(String value) {
        if (value == null) {
            return "";
        }
        StringBuilder sb = new StringBuilder(value.length() + 16);
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            switch (c) {
                case '"':
                    sb.append("\\\"");
                    break;
                case '\\':
                    sb.append("\\\\");
                    break;
                case '\b':
                    sb.append("\\b");
                    break;
                case '\f':
                    sb.append("\\f");
                    break;
                case '\n':
                    sb.append("\\n");
                    break;
                case '\r':
                    sb.append("\\r");
                    break;
                case '\t':
                    sb.append("\\t");
                    break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
                    break;
            }
        }
        return sb.toString();
    }

    public static String quote(String value) {
        if (value == null) {
            return "null";
        }
        return "\"" + escape(value) + "\"";
    }

    public static String helloJson(String deviceName, int port) {
        return "{"
                + "\"ok\":true,"
                + "\"app\":" + quote("칠판 점검 도구") + ","
                + "\"package\":" + quote("kr.helper.boardcheck") + ","
                + "\"deviceName\":" + quote(deviceName) + ","
                + "\"port\":" + port
                + "}";
    }

    public static String pingJson(
            String deviceName,
            long currentTimeMs,
            boolean controlAllowed,
            boolean deviceAdminActive,
            boolean canWriteSettings) {
        return "{"
                + "\"ok\":true,"
                + "\"deviceName\":" + quote(deviceName) + ","
                + "\"currentTimeMs\":" + currentTimeMs + ","
                + "\"controlAllowed\":" + controlAllowed + ","
                + "\"deviceAdminActive\":" + deviceAdminActive + ","
                + "\"canWriteSettings\":" + canWriteSettings
                + "}";
    }

    public static String actionSuccessJson(String action, String message) {
        return "{"
                + "\"ok\":true,"
                + "\"action\":" + quote(action) + ","
                + "\"message\":" + quote(message)
                + "}";
    }

    public static String errorJson(String error) {
        return "{"
                + "\"ok\":false,"
                + "\"error\":" + quote(error)
                + "}";
    }

    public static String statusJson(DiagnosticReport report) {
        StringBuilder sb = new StringBuilder(2048);
        sb.append("{");
        sb.append("\"ok\":true,");
        sb.append("\"deviceName\":").append(quote(report.deviceName)).append(",");
        sb.append("\"checkedAtMs\":").append(report.checkedAtMs).append(",");

        sb.append("\"summary\":{");
        sb.append("\"normalCount\":").append(report.normalCount).append(",");
        sb.append("\"checkCount\":").append(report.checkCount).append(",");
        sb.append("\"problemCount\":").append(report.problemCount).append(",");
        sb.append("\"infoCount\":").append(report.infoCount);
        sb.append("},");

        sb.append("\"problemKeys\":[");
        for (int i = 0; i < report.problemKeys.size(); i++) {
            if (i > 0) sb.append(",");
            sb.append(quote(report.problemKeys.get(i)));
        }
        sb.append("],");

        sb.append("\"sections\":[");
        for (int s = 0; s < report.sections.size(); s++) {
            if (s > 0) sb.append(",");
            DiagnosticSection section = report.sections.get(s);
            sb.append("{");
            sb.append("\"id\":").append(quote(section.id)).append(",");
            sb.append("\"title\":").append(quote(section.title)).append(",");
            sb.append("\"items\":[");
            for (int j = 0; j < section.items.size(); j++) {
                if (j > 0) sb.append(",");
                DiagnosticItem item = section.items.get(j);
                sb.append("{");
                sb.append("\"status\":").append(quote(item.status.tag)).append(",");
                sb.append("\"statusKey\":").append(quote(item.status.jsonKey)).append(",");
                sb.append("\"summary\":").append(quote(item.summary)).append(",");
                sb.append("\"fact\":").append(quote(item.fact)).append(",");
                sb.append("\"inference\":").append(quote(item.inference)).append(",");
                sb.append("\"problemKey\":").append(quote(item.problemKey));
                sb.append("}");
            }
            sb.append("]");
            sb.append("}");
        }
        sb.append("],");

        sb.append("\"causeCandidates\":[");
        for (int i = 0; i < report.causeCandidates.size(); i++) {
            if (i > 0) sb.append(",");
            CauseCandidate c = report.causeCandidates.get(i);
            sb.append("{");
            sb.append("\"name\":").append(quote(c.name)).append(",");
            sb.append("\"likelihood\":").append(quote(c.likelihood)).append(",");
            sb.append("\"reason\":").append(quote(c.reason));
            sb.append("}");
        }
        sb.append("],");

        sb.append("\"cannotVerify\":[");
        for (int i = 0; i < report.cannotVerify.size(); i++) {
            if (i > 0) sb.append(",");
            sb.append(quote(report.cannotVerify.get(i)));
        }
        sb.append("],");

        sb.append("\"nextChecks\":[");
        for (int i = 0; i < report.nextChecks.size(); i++) {
            if (i > 0) sb.append(",");
            sb.append(quote(report.nextChecks.get(i)));
        }
        sb.append("],");

        sb.append("\"reportText\":").append(quote(report.toPlainText()));
        sb.append("}");
        return sb.toString();
    }
}
