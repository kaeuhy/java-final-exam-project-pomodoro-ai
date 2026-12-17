import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

// Gemini API(Google AI Studio)에 요청을 보내고, 응답에서 세션 목록을 꺼내는 클래스
class GeminiClient {

    private static final String MODEL = "gemini-3.5-flash-lite"; // 가볍고 빠른 Flash-Lite 모델
    // API 키는 코드에 쓰지 않고 환경 변수 GEMINI_API_KEY에서 읽는다
    private static final String API_KEY = System.getenv("GEMINI_API_KEY");
    private static final String URL =
            "https://generativelanguage.googleapis.com/v1beta/models/" + MODEL + ":generateContent";

    // 할 일 -> 세션 목록. 예: "자바 공부 1시간, 설거지" -> 자바 공부 (1/2), (2/2), 설거지
    static List<String> splitIntoSessions(String todo) throws Exception {
        if (API_KEY == null || API_KEY.isEmpty()) {
            throw new Exception("GEMINI_API_KEY 환경 변수가 없습니다");
        }
        // 프롬프트: 세션 수를 정하는 규칙을 적어 두고, AI가 세부 계획을 지어내지 않게 한다
        String prompt = "다음 할 일 목록을 25분 집중 세션 목록으로 바꿔 줘. 규칙:\n"
                + "1. 줄바꿈, 마침표, 쉼표로 구분된 할 일 하나 = 세션 하나가 기본.\n"
                + "2. 할 일에 시간이 적혀 있으면(예: 1시간, 50분) 25분으로 나눠 반올림한 수만큼 세션을 만들고, "
                + "이름 뒤에 (1/2), (2/2)처럼 순번을 붙여.\n"
                + "3. 설거지, 빨래 널기처럼 10분 안에 끝나는 짧은 일이 여러 개면, 합쳐서 25분을 넘지 않게 "
                + "한 세션으로 묶고 ' + '로 이어 써 (예: 설거지 + 빨래 널기). 짧은 일이 하나뿐이면 그대로 한 세션.\n"
                + "4. 사용자가 쓰지 않은 세부 내용(주제, 단계, 방법)을 지어내지 말고 사용자가 쓴 표현을 그대로 써.\n"
                + "5. 한 줄에 세션 하나씩, 번호나 다른 설명은 쓰지 마. 최대 8줄.\n\n"
                + todo;
        // 요청 본문(JSON). thinkingLevel을 minimal로 해서 생각 단계를 줄이고 빠르게 응답받는다
        String body = "{\"contents\":[{\"parts\":[{\"text\":\"" + escape(prompt) + "\"}]}],"
                + "\"generationConfig\":{\"thinkingConfig\":{\"thinkingLevel\":\"minimal\"}}}";

        // POST 요청 만들기 (API 키는 x-goog-api-key 헤더로 보낸다)
        HttpRequest request = HttpRequest.newBuilder(URI.create(URL))
                .header("Content-Type", "application/json")
                .header("x-goog-api-key", API_KEY)
                .timeout(Duration.ofSeconds(30))
                .POST(HttpRequest.BodyPublishers.ofString(body))
                .build();
        HttpResponse<String> response = null;
        // 503(서버가 바쁨)이면 2초, 4초 쉬고 다시 요청 (최대 3번), 다른 오류는 바로 실패
        for (int attempt = 1; attempt <= 3; attempt++) {
            response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
            if (response.statusCode() != 503 || attempt == 3) break;
            Thread.sleep(2000L * attempt); // SwingWorker 스레드라 화면은 안 멈춤
        }
        if (response.statusCode() != 200) { // 실패하면 응답 앞부분을 오류 메시지로 보여 준다
            String detail = response.body();
            if (detail.length() > 300) detail = detail.substring(0, 300) + "...";
            throw new Exception("HTTP " + response.statusCode() + "\n" + detail);
        }
        return parseSessions(extractText(response.body()));
    }

    // AI 답변을 줄 단위로 나누고 앞의 번호, 기호를 지운다 (예: "1. 설거지" -> "설거지")
    static List<String> parseSessions(String text) {
        List<String> sessions = new ArrayList<>();
        for (String line : text.split("\n")) {
            line = line.replaceAll("^\\s*([0-9]+[.)]|[-*•])\\s*", "").trim();
            if (!line.isEmpty()) sessions.add(line);
        }
        return sessions;
    }

    // 문자열을 JSON 안에 넣을 수 있게 바꾼다 (따옴표, 역슬래시, 줄바꿈, 탭)
    static String escape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"")
                .replace("\r", "").replace("\n", "\\n").replace("\t", "\\t");
    }

    // 응답 JSON에서 첫 번째 "text" 값만 꺼낸다 (JSON 라이브러리 없이 한 글자씩 읽음)
    static String extractText(String json) throws Exception {
        int key = json.indexOf("\"text\"");
        if (key < 0) throw new Exception("응답에 text가 없습니다");
        int start = json.indexOf('"', json.indexOf(':', key) + 1) + 1; // 값의 첫 따옴표 다음 칸

        StringBuilder sb = new StringBuilder();
        for (int i = start; i < json.length(); i++) {
            char c = json.charAt(i);
            if (c == '"') break;              // 닫는 따옴표 = 문자열 끝
            if (c == '\\') {                  // 역슬래시로 시작하는 특수문자 처리
                char n = json.charAt(++i);
                if (n == 'n') sb.append('\n');
                else if (n == 't') sb.append('\t');
                else if (n == 'u') {          // 유니코드 표기 (u + 16진수 4자리)
                    sb.append((char) Integer.parseInt(json.substring(i + 1, i + 5), 16));
                    i += 4;
                } else sb.append(n);          // 따옴표, 역슬래시, 슬래시는 그대로
            } else {
                sb.append(c);
            }
        }
        return sb.toString();
    }
}