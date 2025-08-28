package org.vinni.cliente.gui;

import org.vinni.dto.MiDatagrama;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.UUID;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * author: Nataly Vargas (UI mejorada + estado de conexión + progreso de envío)
 */
public class PrincipalCli extends JFrame {

    private final int PORT = 12345;

    // Parámetros de transmisión
    private static final int SOCKET_TIMEOUT_MS = 1200; // timeout para esperar ACK
    private static final int MAX_RETRY = 8;            // reintentos por paquete
    private static final int RAW_CHUNK = 700;          // bytes por bloque antes de Base64

    // ---- UI ----
    private JTextField ipTxt;
    private JLabel statusDot;
    private JLabel statusLbl;
    private JButton bConectar;

    private JTextField mensajeTxt;
    private JButton btEnviar;

    private JButton btArchivo;
    private JProgressBar progress;
    private JLabel progresoLbl;

    private JTextArea mensajesTxt;

    public PrincipalCli() {
        initLookAndFeel();
        initComponents();
        this.mensajesTxt.setEditable(false);
    }

    private void initLookAndFeel() {
        try {
            for (UIManager.LookAndFeelInfo info : UIManager.getInstalledLookAndFeels()) {
                if ("Nimbus".equalsIgnoreCase(info.getName())) {
                    UIManager.setLookAndFeel(info.getClassName());
                    break;
                }
            }
        } catch (Exception ignored) {}
    }

    private void initComponents() {
        setTitle("Cliente UDP : LUING");
        setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
        setMinimumSize(new Dimension(720, 520));
        setLocationRelativeTo(null);

        JPanel root = new JPanel(new BorderLayout(12, 12));
        root.setBorder(new EmptyBorder(12, 12, 12, 12));
        setContentPane(root);

        // ===== Header =====
        JPanel header = new JPanel(new BorderLayout(10, 10));
        header.setBorder(new EmptyBorder(8, 10, 8, 10));
        header.setBackground(new Color(245, 247, 250));

        JLabel title = new JLabel("CLIENTE UDP : LUING");
        title.setFont(title.getFont().deriveFont(Font.BOLD, 18f));
        title.setForeground(new Color(30, 64, 175));

        JPanel rightHeader = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 0));
        rightHeader.setOpaque(false);

        JLabel ipLbl = new JLabel("IP Servidor:");
        ipTxt = new JTextField("127.0.0.1", 12);

        bConectar = new JButton("Conectar");
        bConectar.addActionListener(e -> new Thread(this::probarConexion, "PING-Thread").start());

        statusDot = new JLabel("\u25CF"); // punto
        statusDot.setForeground(new Color(180, 0, 0));
        statusLbl = new JLabel("Desconectado");

        rightHeader.add(ipLbl);
        rightHeader.add(ipTxt);
        rightHeader.add(bConectar);
        rightHeader.add(statusDot);
        rightHeader.add(statusLbl);

        header.add(title, BorderLayout.WEST);
        header.add(rightHeader, BorderLayout.EAST);

        // ===== Centro =====
        JSplitPane split = new JSplitPane(JSplitPane.VERTICAL_SPLIT);
        split.setResizeWeight(0.45);

        // Panel superior: envío
        JPanel top = new JPanel();
        top.setLayout(new BoxLayout(top, BoxLayout.Y_AXIS));
        top.setBorder(BorderFactory.createTitledBorder("Enviar"));

        // Línea mensaje
        JPanel msgLine = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 8));
        JLabel msgLbl = new JLabel("Mensaje:");
        mensajeTxt = new JTextField(40);
        btEnviar = new JButton("Enviar mensaje");
        btEnviar.addActionListener(e -> enviarMensaje());
        msgLine.add(msgLbl);
        msgLine.add(mensajeTxt);
        msgLine.add(btEnviar);

        // Línea archivo
        JPanel fileLine = new JPanel(new FlowLayout(FlowLayout.LEFT, 10, 8));
        btArchivo = new JButton("Enviar archivo…");
        btArchivo.addActionListener(e -> {
            JFileChooser chooser = new JFileChooser();
            int r = chooser.showOpenDialog(this);
            if (r == JFileChooser.APPROVE_OPTION) {
                File f = chooser.getSelectedFile();
                new Thread(() -> enviarArchivo(f), "SEND-FILE").start();
            }
        });
        progresoLbl = new JLabel("Progreso: 0%");
        progress = new JProgressBar(0, 100);
        progress.setPreferredSize(new Dimension(320, 22));
        progress.setStringPainted(true);
        fileLine.add(btArchivo);
        fileLine.add(progress);
        fileLine.add(progresoLbl);

        top.add(msgLine);
        top.add(fileLine);

        // Panel inferior: log
        JPanel bottom = new JPanel(new BorderLayout(8, 8));
        bottom.setBorder(BorderFactory.createTitledBorder("Registro"));

        mensajesTxt = new JTextArea(12, 40);
        mensajesTxt.setFont(new Font("Consolas", Font.PLAIN, 13));
        mensajesTxt.setLineWrap(true);
        mensajesTxt.setWrapStyleWord(true);
        JScrollPane scrollLog = new JScrollPane(mensajesTxt);
        bottom.add(scrollLog, BorderLayout.CENTER);

        split.setTopComponent(top);
        split.setBottomComponent(bottom);

        root.add(header, BorderLayout.NORTH);
        root.add(split, BorderLayout.CENTER);

        pack();
    }

    public static void main(String[] args) {
        EventQueue.invokeLater(() -> new PrincipalCli().setVisible(true));
    }

    // ================== Estado de conexión (PING) ==================

    private void probarConexion() {
        String ip = ipTxt.getText().trim();
        if (ip.isEmpty()) ip = "127.0.0.1";

        boolean ok = false;
        try (DatagramSocket sock = new DatagramSocket()) {
            sock.setSoTimeout(700);
            // Enviamos un mensaje simple (el servidor responderá ACK|MSG)
            byte[] data = "PING".getBytes(StandardCharsets.UTF_8);
            DatagramPacket pkt = new DatagramPacket(data, data.length, InetAddress.getByName(ip), PORT);
            sock.send(pkt);

            byte[] buf = new byte[1024];
            DatagramPacket reply = new DatagramPacket(buf, buf.length);
            sock.receive(reply);

            String ack = new String(reply.getData(), reply.getOffset(), reply.getLength(), StandardCharsets.UTF_8).trim();
            ok = "ACK|MSG".equals(ack); // el servidor envía esto para mensajes "libres"
        } catch (Exception e) {
            // ok queda en false
        }

        setConnected(ok);

        // Copias finales para usarlas dentro de la lambda
        final boolean okFinal = ok;
        final String ipFinal = ip;

        SwingUtilities.invokeLater(() -> {
            if (okFinal) {
                mensajesTxt.append("Conectado al servidor " + ipFinal + ":" + PORT + "\n");
            } else {
                mensajesTxt.append("No se pudo conectar (PING sin respuesta)\n");
            }
        });
    }

    private void setConnected(boolean connected) {
        SwingUtilities.invokeLater(() -> {
            statusDot.setForeground(connected ? new Color(0, 160, 60) : new Color(180, 0, 0));
            statusLbl.setText(connected ? "Conectado" : "Desconectado");
        });
    }

    // ================== Mensajería simple ==================

    private void enviarMensaje() {
        String ip = ipTxt.getText().trim();
        if (ip.isEmpty()) ip = "127.0.0.1";
        String mensaje = mensajeTxt.getText();
        if (mensaje.isEmpty()) {
            JOptionPane.showMessageDialog(this, "No hay mensaje para enviar");
            return;
        }
        try (DatagramSocket canal = new DatagramSocket()) {
            DatagramPacket mensajeDG = MiDatagrama.crearDataG(ip, PORT, mensaje);
            canal.send(mensajeDG);
            mensajesTxt.append("Mensaje enviado\n");
        } catch (SocketException ex) {
            Logger.getLogger(PrincipalCli.class.getName()).log(Level.SEVERE, null, ex);
            mensajesTxt.append("Error Socket: " + ex.getMessage() + "\n");
        } catch (IOException ex) {
            Logger.getLogger(PrincipalCli.class.getName()).log(Level.SEVERE, null, ex);
            mensajesTxt.append("Error IO: " + ex.getMessage() + "\n");
        }
    }

    // ================== Envío de archivo por UDP con ACK ==================

    private void enviarArchivo(File file) {
        String ip = ipTxt.getText().trim();
        if (ip.isEmpty()) ip = "127.0.0.1";

        if (file == null || !file.exists()) {
            SwingUtilities.invokeLater(() -> mensajesTxt.append("Archivo no válido.\n"));
            return;
        }

        String id = UUID.randomUUID().toString();
        String filename = file.getName();
        long filesize = file.length();

        SwingUtilities.invokeLater(() -> {
            mensajesTxt.append("Iniciando envío: " + filename + " (" + filesize + " bytes) id=" + id + "\n");
            progress.setValue(0);
            progresoLbl.setText("Progreso: 0%");
        });

        long totalBlocks = (filesize + RAW_CHUNK - 1) / RAW_CHUNK;
        long sentBlocks = 0;

        try (DatagramSocket socket = new DatagramSocket()) {
            socket.setSoTimeout(SOCKET_TIMEOUT_MS);
            InetAddress addr = InetAddress.getByName(ip);

            // 1) START
            String start = "START|" + id + "|" + filename + "|" + filesize;
            if (!sendWithAck(socket, addr, PORT, start, "ACK|" + id + "|START")) {
                log("Fallo en START. Cancelado.");
                return;
            }
            log("ACK START recibido.");

            // 2) DATA por bloques
            long seq = 0;
            try (InputStream in = new BufferedInputStream(new FileInputStream(file))) {
                byte[] buffer = new byte[RAW_CHUNK];
                int n;
                while ((n = in.read(buffer)) != -1) {
                    String b64 = Base64.getEncoder().encodeToString(copyOf(buffer, n));
                    String dataMsg = "DATA|" + id + "|" + seq + "|" + b64;

                    if (!sendWithAck(socket, addr, PORT, dataMsg, "ACK|" + id + "|" + seq)) {
                        log("Fallo enviando bloque seq=" + seq + ". Cancelado.");
                        return;
                    }

                    seq++;
                    sentBlocks++;

                    final int percent = (int) Math.min(100, (sentBlocks * 100) / Math.max(1, totalBlocks));
                    SwingUtilities.invokeLater(() -> {
                        progress.setValue(percent);
                        progresoLbl.setText("Progreso: " + percent + "%");
                    });

                    if (seq % 50 == 0) log("Progreso: enviado bloque " + seq);
                }
            }

            // 3) END
            String end = "END|" + id;
            if (!sendWithAck(socket, addr, PORT, end, "ACK|" + id + "|END|OK", "ACK|" + id + "|END|ERROR")) {
                log("Fallo en END (sin ACK). El servidor podría haber recibido parcial.");
                return;
            }
            log("Transferencia finalizada (END ACK).");
            SwingUtilities.invokeLater(() -> {
                progress.setValue(100);
                progresoLbl.setText("Progreso: 100%");
            });

        } catch (IOException e) {
            log("Error al enviar archivo: " + e.getMessage());
        }
    }

    /**
     * Envía un datagrama y espera un ACK exacto (una de las respuestas válidas).
     * Reintenta hasta MAX_RETRY veces.
     */
    private boolean sendWithAck(DatagramSocket socket, InetAddress addr, int port,
                                String payload, String... anyValidAck) {
        byte[] data = payload.getBytes(StandardCharsets.UTF_8);
        DatagramPacket pkt = new DatagramPacket(data, data.length, addr, port);

        byte[] buf = new byte[2048];
        DatagramPacket ackPkt = new DatagramPacket(buf, buf.length);

        for (int i = 0; i < MAX_RETRY; i++) {
            try {
                socket.send(pkt);

                socket.receive(ackPkt);
                String ack = new String(ackPkt.getData(), ackPkt.getOffset(), ackPkt.getLength(), StandardCharsets.UTF_8).trim();

                for (String valid : anyValidAck) {
                    if (ack.equals(valid)) {
                        return true;
                    }
                }
            } catch (SocketTimeoutException te) {
                // reintento silencioso
            } catch (IOException e) {
                log("IO al enviar/recibir: " + e.getMessage());
            }
        }
        return false;
    }

    private static byte[] copyOf(byte[] src, int len) {
        byte[] out = new byte[len];
        System.arraycopy(src, 0, out, 0, len);
        return out;
    }

    private void log(String s) {
        SwingUtilities.invokeLater(() -> mensajesTxt.append(s + "\n"));
    }
}
