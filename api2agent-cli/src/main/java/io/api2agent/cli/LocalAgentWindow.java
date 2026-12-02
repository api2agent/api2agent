package io.api2agent.cli;

import com.fasterxml.jackson.databind.node.ObjectNode;
import io.api2agent.studio.StudioLocalAgent;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.Font;
import java.awt.GraphicsEnvironment;
import java.awt.GridLayout;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JTextArea;
import javax.swing.SwingUtilities;
import javax.swing.SwingWorker;

final class LocalAgentWindow {
    record Operation(String id, String method, String path, ObjectNode arguments) {
        @Override
        public String toString() {
            return method + " " + path;
        }
    }

    private LocalAgentWindow() {}

    static void open(List<Operation> operations, List<String> protocols, StudioLocalAgent agent, Duration lease) throws Exception {
        if (GraphicsEnvironment.isHeadless()) {
            throw new CliProblem("DESKTOP_REQUIRED", "Open the local agent on a computer with a desktop session.");
        }
        var closed = new CountDownLatch(1);
        var opening = new FutureTask<>(() -> window(operations, protocols, agent, closed));
        SwingUtilities.invokeAndWait(opening);
        var frame = opening.get();
        try {
            closed.await(lease.toMillis(), TimeUnit.MILLISECONDS);
        } finally {
            SwingUtilities.invokeAndWait(frame::dispose);
        }
    }

    private static JFrame window(List<Operation> operations, List<String> protocols,
                                 StudioLocalAgent agent, CountDownLatch closed) {
        var frame = new JFrame("API2Agent - Local test");
        frame.setDefaultCloseOperation(JFrame.DISPOSE_ON_CLOSE);
        frame.addWindowListener(new WindowAdapter() {
            @Override
            public void windowClosed(WindowEvent event) {
                closed.countDown();
            }
        });

        var operation = new JComboBox<>(operations.toArray(Operation[]::new));
        var protocol = new JComboBox<>(protocols.toArray(String[]::new));
        var run = new JButton("Run test");
        var status = new JLabel("Ready");
        var fields = new JPanel(new GridLayout(2, 1, 0, 9));
        fields.add(field("Operation", operation));
        fields.add(field("Protocol", protocol));

        var response = new JTextArea(12, 48);
        response.getAccessibleContext().setAccessibleName("Test response");
        response.setFont(new Font(Font.MONOSPACED, Font.PLAIN, 14));
        response.setEditable(false);
        response.setLineWrap(true);
        response.setWrapStyleWord(true);
        response.setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

        var actions = new JPanel(new BorderLayout(12, 0));
        actions.add(status, BorderLayout.CENTER);
        actions.add(run, BorderLayout.EAST);
        var content = new JPanel(new BorderLayout(0, 14));
        content.setBorder(BorderFactory.createEmptyBorder(22, 24, 22, 24));
        content.add(fields, BorderLayout.NORTH);
        content.add(new JScrollPane(response), BorderLayout.CENTER);
        content.add(actions, BorderLayout.SOUTH);

        Runnable reset = () -> {
            status.setText("Ready");
            response.setText("");
        };
        operation.addActionListener(event -> reset.run());
        protocol.addActionListener(event -> reset.run());
        run.addActionListener(event -> {
            var selection = operations.get(operation.getSelectedIndex());
            String transport = protocols.get(protocol.getSelectedIndex());
            run.setEnabled(false);
            operation.setEnabled(false);
            protocol.setEnabled(false);
            status.setText("Running test...");
            response.setText("");
            new SwingWorker<ObjectNode, Void>() {
                @Override
                protected ObjectNode doInBackground() {
                    return agent.verify(transport, selection.id(), selection.arguments());
                }

                @Override
                protected void done() {
                    try {
                        var result = get();
                        boolean passed = "PASSED".equals(result.path("status").asText());
                        String outcome = passed ? "Passed" : "Failed";
                        var upstream = result.path("upstreamStatus");
                        status.setText(upstream.isIntegralNumber() ? "%s | HTTP %s".formatted(outcome, upstream) : outcome);
                        var body = result.at("/body/body");
                        response.setText(passed
                                ? body.isMissingNode() ? "No response body." : body.toPrettyString()
                                : "Test failed: " + result.path("code").asText("PROTOCOL_ERROR"));
                        response.setCaretPosition(0);
                    } catch (Exception failure) {
                        status.setText("Failed");
                        response.setText("The local test could not finish. Try again.");
                    } finally {
                        operation.setEnabled(true);
                        protocol.setEnabled(true);
                        run.setEnabled(true);
                    }
                }
            }.execute();
        });

        frame.setContentPane(content);
        frame.getRootPane().setDefaultButton(run);
        frame.pack();
        frame.setMinimumSize(new Dimension(420, 300));
        frame.setLocationRelativeTo(null);
        frame.setVisible(true);
        return frame;
    }

    private static JPanel field(String caption, JComboBox<?> input) {
        var panel = new JPanel(new BorderLayout(8, 0));
        var label = new JLabel(caption);
        label.setPreferredSize(new Dimension(70, 24));
        label.setLabelFor(input);
        panel.add(label, BorderLayout.WEST);
        panel.add(input, BorderLayout.CENTER);
        return panel;
    }
}
