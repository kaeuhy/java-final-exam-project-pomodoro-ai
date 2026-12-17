import javax.swing.*;
import java.awt.*;
import java.util.ArrayList;
import java.util.List;

// AI 포모도로 타이머
// 오늘 할 일을 입력하면 Gemini가 25분 세션 목록으로 나누고, 타이머가 세션을 순서대로 진행한다
public class PomodoroAI extends JFrame {

    private static final int STUDY_SECONDS = 25 * 60; // 한 세션 = 25분 (시연 때는 5로 바꿔 확인)

    private int remainSeconds = STUDY_SECONDS; // 남은 시간(초)
    private int doneCount = 0;                 // 완료한 세션 수
    private int current = -1;                  // 진행 중인 세션 위치 (-1 = 진행할 세션 없음)

    // 화면 구성 요소
    private JTextArea todoArea = new JTextArea(3, 30);
    private JButton aiBtn = new JButton("AI로 세션 나누기");
    private DefaultListModel<String> sessionModel = new DefaultListModel<>();
    private JList<String> sessionList = new JList<>(sessionModel);
    private JLabel sessionLabel = new JLabel("할 일을 입력하고 AI로 세션을 나눠 보세요", SwingConstants.CENTER);
    private JLabel timeLabel = new JLabel("25:00", SwingConstants.CENTER);
    private JLabel countLabel = new JLabel("완료 세션: 0");
    private JButton startBtn = new JButton("시작");
    private JButton stopBtn = new JButton("정지");
    private JButton resetBtn = new JButton("초기화");
    private JButton doneBtn = new JButton("완료");
    private JButton editBtn = new JButton("수정");
    private JButton deleteBtn = new JButton("삭제");

    // 1000ms(1초)마다 tick() 호출
    private Timer timer = new Timer(1000, e -> tick());

    public PomodoroAI() {
        setTitle("AI 포모도로 타이머");
        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setLayout(new BorderLayout(10, 10));

        // 위쪽: 할 일 입력창 + AI 버튼
        JPanel inputPanel = new JPanel(new BorderLayout(8, 0));
        inputPanel.setBorder(BorderFactory.createTitledBorder("오늘 할 일 (한 줄에 하나씩)"));
        inputPanel.add(new JScrollPane(todoArea), BorderLayout.CENTER);
        inputPanel.add(aiBtn, BorderLayout.EAST);
        add(inputPanel, BorderLayout.NORTH);

        // 가운데: 지금 할 일 + 남은 시간
        JPanel centerPanel = new JPanel(new BorderLayout());
        sessionLabel.setFont(new Font("SansSerif", Font.BOLD, 16));
        timeLabel.setFont(new Font("SansSerif", Font.BOLD, 60));
        centerPanel.add(sessionLabel, BorderLayout.NORTH);
        centerPanel.add(timeLabel, BorderLayout.CENTER);
        add(centerPanel, BorderLayout.CENTER);

        // 오른쪽: 세션 목록 + 수정/삭제 버튼
        sessionList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION); // 한 번에 하나만 선택
        JScrollPane listPane = new JScrollPane(sessionList);
        listPane.setBorder(BorderFactory.createTitledBorder("세션 목록"));
        JPanel listButtons = new JPanel();
        listButtons.add(editBtn);
        listButtons.add(deleteBtn);
        JPanel listPanel = new JPanel(new BorderLayout());
        listPanel.setPreferredSize(new Dimension(230, 0));
        listPanel.add(listPane, BorderLayout.CENTER);
        listPanel.add(listButtons, BorderLayout.SOUTH);
        add(listPanel, BorderLayout.EAST);

        // 아래쪽: 완료 세션 수 + 시작/정지/초기화/완료 버튼
        JPanel buttonPanel = new JPanel();
        buttonPanel.add(countLabel);
        buttonPanel.add(startBtn);
        buttonPanel.add(stopBtn);
        buttonPanel.add(resetBtn);
        buttonPanel.add(doneBtn);
        add(buttonPanel, BorderLayout.SOUTH);

        // 버튼 이벤트 연결 (람다식)
        aiBtn.addActionListener(e -> askAI());
        startBtn.addActionListener(e -> timer.start());
        stopBtn.addActionListener(e -> timer.stop());
        resetBtn.addActionListener(e -> {
            timer.stop();
            remainSeconds = STUDY_SECONDS;
            updateTimeLabel();
        });
        doneBtn.addActionListener(e -> completeSession()); // 25분 전에 끝내면 바로 완료 처리
        editBtn.addActionListener(e -> editSession());
        deleteBtn.addActionListener(e -> deleteSession());

        setSize(700, 420);
        setVisible(true);
    }

    // AI 버튼: 입력한 할 일을 Gemini에 보내 세션 목록을 받는다
    private void askAI() {
        String todo = todoArea.getText().trim();
        if (todo.isEmpty()) {
            JOptionPane.showMessageDialog(this, "할 일을 먼저 입력하세요.");
            return;
        }
        aiBtn.setEnabled(false);
        aiBtn.setText("AI 응답 대기 중...");

        // AI 응답은 몇 초 걸리므로 SwingWorker로 다른 스레드에서 요청한다 (화면 멈춤 방지)
        new SwingWorker<List<String>, Void>() {
            protected List<String> doInBackground() throws Exception { // 별도 스레드에서 실행
                return GeminiClient.splitIntoSessions(todo);
            }

            protected void done() { // 요청이 끝나면 화면 스레드에서 실행
                List<String> sessions;
                try {
                    sessions = get();
                } catch (Exception ex) {
                    // 키가 없거나 인터넷이 안 되면 입력한 줄을 그대로 세션으로 쓴다
                    Throwable cause = (ex.getCause() != null) ? ex.getCause() : ex;
                    JOptionPane.showMessageDialog(PomodoroAI.this,
                            "AI 호출 실패: " + cause.getMessage() + "\n입력한 줄을 그대로 세션으로 사용합니다.");
                    sessions = splitLines(todo);
                }
                addSessions(sessions);
                todoArea.setText(""); // 다음 할 일을 바로 입력할 수 있게 비운다
                aiBtn.setEnabled(true);
                aiBtn.setText("AI로 세션 나누기");
            }
        }.execute();
    }

    // 새 세션을 기존 목록 뒤에 붙인다 (진행 중인 세션과 완료 기록은 그대로)
    // 번호는 붙이지 않는다: 중간 세션을 지우면 번호가 어긋나기 때문
    private void addSessions(List<String> sessions) {
        int firstNew = sessionModel.size();
        for (String s : sessions) sessionModel.addElement(s);
        if (current < 0 && firstNew < sessionModel.size()) { // 진행할 세션이 없었으면 새 세션부터
            current = firstNew;
            remainSeconds = STUDY_SECONDS;
            updateTimeLabel();
        }
        updateSessionLabel();
    }

    // 수정 버튼: 선택한 세션 이름을 바꾼다 ([완료] 표시는 유지)
    private void editSession() {
        int i = sessionList.getSelectedIndex();
        if (i < 0) {
            JOptionPane.showMessageDialog(this, "수정할 세션을 목록에서 선택하세요.");
            return;
        }
        String old = sessionModel.get(i);
        String done = old.startsWith("[완료] ") ? "[완료] " : "";
        String input = JOptionPane.showInputDialog(this, "세션 이름", old.substring(done.length()));
        if (input == null || input.trim().isEmpty()) return; // 취소하거나 비우면 그대로
        sessionModel.set(i, done + input.trim());
        updateSessionLabel();
    }

    // 삭제 버튼: 선택한 세션을 지운다. 진행 중인 세션이면 타이머를 멈추고 다음 세션으로
    private void deleteSession() {
        int i = sessionList.getSelectedIndex();
        if (i < 0) {
            JOptionPane.showMessageDialog(this, "삭제할 세션을 목록에서 선택하세요.");
            return;
        }
        sessionModel.remove(i);
        if (i < current) {
            current--;                     // 앞쪽 세션이 지워지면 한 칸 당겨짐
        } else if (i == current) {
            timer.stop();
            remainSeconds = STUDY_SECONDS;
            updateTimeLabel();
            if (current >= sessionModel.size()) current = -1; // 마지막이었으면 진행할 세션 없음
        }
        updateSessionLabel();
    }

    // AI를 쓸 수 없을 때: 입력한 줄을 그대로 세션으로 만든다
    private List<String> splitLines(String text) {
        List<String> list = new ArrayList<>();
        for (String line : text.split("\n")) {
            if (!line.trim().isEmpty()) list.add(line.trim());
        }
        return list;
    }

    // 1초마다 호출: 남은 시간을 1 줄이고, 0이 되면 완료 처리
    private void tick() {
        remainSeconds--;
        updateTimeLabel();

        if (remainSeconds <= 0) completeSession(); // 25분 끝
    }

    // 지금 세션을 완료 처리하고 다음 세션으로 넘어간다 (25분 종료, 완료 버튼 모두 여기로)
    private void completeSession() {
        timer.stop();
        doneCount++;
        countLabel.setText("완료 세션: " + doneCount);

        String message = "25분 완료! 5분 쉬세요.";
        if (current >= 0) {     // 세션이 있으면 [완료] 표시 후 다음 세션으로
            sessionModel.set(current, "[완료] " + sessionModel.get(current));
            current++;
            if (current >= sessionModel.size()) {
                current = -1;
                message = "모든 세션을 마쳤습니다!";
            } else {
                message = "세션 완료! 5분 쉬고 다음 세션을 시작하세요.";
            }
        }
        JOptionPane.showMessageDialog(this, message);
        remainSeconds = STUDY_SECONDS;
        updateTimeLabel();
        updateSessionLabel();
    }

    // 남은 초를 "MM:SS"로 표시 (예: 1497초 -> 24:57)
    private void updateTimeLabel() {
        int min = remainSeconds / 60;
        int sec = remainSeconds % 60;
        timeLabel.setText(String.format("%02d:%02d", min, sec));
    }

    // 지금 할 일을 가운데 라벨과 목록 선택으로 보여 준다
    private void updateSessionLabel() {
        if (current >= 0) {
            sessionLabel.setText("지금 할 일: " + sessionModel.get(current));
            sessionList.setSelectedIndex(current);
        } else {
            sessionLabel.setText(sessionModel.isEmpty() ? "할 일을 입력하고 AI로 세션을 나눠 보세요" : "모든 세션 완료");
            sessionList.clearSelection();
        }
    }

    public static void main(String[] args) {
        // Swing 화면은 이벤트 디스패치 스레드에서 만든다
        SwingUtilities.invokeLater(() -> new PomodoroAI());
    }
}
