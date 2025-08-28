package org.vinni.servidor.gui;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import java.awt.*;
import java.awt.event.MouseAdapter;
import java.awt.event.MouseEvent;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Author: Nataly Vargas
 */
public class PrincipalSrv extends JFrame {

    private final int PORT = 12345;
    private final File SAVE_DIR = new File("C:\\udp_server"); // cambia si quieres

    // ---- UI ----
    private JButton bIniciar;
    private JButton bAbrirArchivo;
    private JButton bAbrirCarpeta;
    private JLabel lTitulo;
    private JTextArea mensajesTxt;
    private JScrollPane scrollLog;
    private JList<String> listaArchivos;
    private DefaultListModel<String> archivosModel;

    // Estado de transferencias en curso: id -> Transfer
    private final Map<String, Transfer> transfers = new ConcurrentHashMap<>();
    private volatile boolean running = false;

    public PrincipalSrv() {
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
        setTitle("Servidor UDP – Recepción de Archivos");
        setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
        setMinimumSize(new Dimension(720, 520));
        setLocationRelativeTo(null);

        // ====== Panels base ======
        JPanel root = new JPanel(new BorderLayout(12, 12));
        root.setBorder(new EmptyBorder(12, 12, 12, 12));
        setContentPane(root);

        // Header
        JPanel header = new JPanel(new BorderLayout());
        header.setBorder(new EmptyBorder(8, 10, 8, 10));
        header.setBackground(new Color(245, 247, 250));

        lTitulo = new JLabel("SERVIDOR UDP : FERINK");
        lTitulo.setFont(lTitulo.getFont().deriveFont(Font.BOLD, 18f));
        lTitulo.setForeground(new Color(30, 64, 175));

        bIniciar = new JButton("Iniciar servidor");
        bIniciar.setFont(bIniciar.getFont().deriveFont(Font.PLAIN, 14f));
        bIniciar.addActionListener(e -> bIniciarActionPerformed());

        header.add(lTitulo, BorderLayout.WEST);
        header.add(bIniciar, BorderLayout.EAST);

        // Centro: split con archivos (izq) y log (der)
        JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT);
        split.setResizeWeight(0.35);

        // Panel izq: archivos recibidos
        JPanel pLeft = new JPanel(new BorderLayout(8, 8));
        pLeft.setBorder(BorderFactory.createTitledBorder("Archivos recibidos"));

        archivosModel = new DefaultListModel<>();
        listaArchivos = new JList<>(archivosModel);
        listaArchivos.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        listaArchivos.setFont(new Font("Consolas", Font.PLAIN, 12));
        listaArchivos.addMouseListener(new MouseAdapter() {
            @Override public void mouseClicked(MouseEvent e) {
                if (e.getClickCount() == 2) abrirSeleccionado();
            }
        });

        JScrollPane scrollArchivos = new JScrollPane(listaArchivos);
        pLeft.add(scrollArchivos, BorderLayout.CENTER);

        JPanel pLeftBtns = new JPanel(new FlowLayout(FlowLayout.RIGHT, 8, 8));
        bAbrirArchivo = new JButton("Abrir seleccionado");
        bAbrirArchivo.addActionListener(e -> abrirSeleccionado());
        bAbrirCarpeta = new JButton("Abrir carpeta");
        bAbrirCarpeta.addActionListener(e -> abrirCarpeta());
        pLeftBtns.add(bAbrirCarpeta);
        pLeftBtns.add(bAbrirArchivo);
        pLeft.add(pLeftBtns, BorderLayout.SOUTH);

        // Panel der: log
        JPanel pRight = new JPanel(new BorderLayout(8, 8));
        pRight.setBorder(BorderFactory.createTitledBorder("Registro"));
        mensajesTxt = new JTextArea(12, 40);
        mensajesTxt.setFont(new Font("Consolas", Font.PLAIN, 13));
        mensajesTxt.setLineWrap(true);
        mensajesTxt.setWrapStyleWord(true);
        scrollLog = new JScrollPane(mensajesTxt);
        pRight.add(scrollLog, BorderLayout.CENTER);

        split.setLeftComponent(pLeft);
        split.setRightComponent(pRight);

        root.add(header, BorderLayout.NORTH);
        root.add(split, BorderLayout.CENTER);
        pack();
    }

    public static void main(String[] args) {
        EventQueue.invokeLater(() -> new PrincipalSrv().setVisible(true));
    }

    private void bIniciarActionPerformed() {
        iniciar();
    }

    private void iniciar() {
        if (running) return;
        running = true;
        append("Servidor UDP iniciado en el puerto " + PORT);

        if (!SAVE_DIR.exists() && !SAVE_DIR.mkdirs()) {
            append("No pude crear el directorio de destino: " + SAVE_DIR.getAbsolutePath());
        }

        bIniciar.setEnabled(false);

        new Thread(() -> {
            try (DatagramSocket socket = new DatagramSocket(PORT)) {
                socket.setSoTimeout(0);
                byte[] buf = new byte[64 * 1024];

                while (running) {
                    DatagramPacket dp = new DatagramPacket(buf, buf.length);
                    socket.receive(dp);

                    String msg = new String(dp.getData(), dp.getOffset(), dp.getLength(), StandardCharsets.UTF_8).trim();

                    if (msg.startsWith("START|")) {
                        handleStart(msg, dp, socket);
                    } else if (msg.startsWith("DATA|")) {
                        handleData(msg, dp, socket);
                    } else if (msg.startsWith("END|")) {
                        handleEnd(msg, dp, socket);
                    } else {
                        append(from(dp) + " -> " + msg);
                        send(socket, dp, "ACK|MSG");
                    }
                }
            } catch (IOException e) {
                append("Error en socket: " + e.getMessage());
            } finally {
                transfers.values().forEach(Transfer::safeClose);
                transfers.clear();
                append("Servidor detenido.");
            }
        }, "UDP-Server-Thread").start();
    }

    // === Manejadores de protocolo ===

    private void handleStart(String msg, DatagramPacket dp, DatagramSocket socket) {
        // START|<id>|<filename>|<filesize>
        String[] parts = msg.split("\\|", 4);
        if (parts.length < 4) {
            append("START mal formado desde " + from(dp));
            send(socket, dp, "ACK|ERROR|START|MALFORMED");
            return;
        }
        String id = parts[1].trim();
        String filename = sanitizeFilename(parts[2].trim());
        long size;
        try {
            size = Long.parseLong(parts[3].trim());
        } catch (NumberFormatException e) {
            append("Tamaño inválido en START: " + parts[3]);
            send(socket, dp, "ACK|ERROR|START|SIZE");
            return;
        }

        File out = uniqueFile(new File(SAVE_DIR, filename));
        Transfer t = new Transfer(id, out, size);
        transfers.put(id, t);
        append("START id=" + id + " archivo=" + out.getName() + " bytes=" + size + " desde " + from(dp));
        send(socket, dp, "ACK|" + id + "|START");
    }

    private void handleData(String msg, DatagramPacket dp, DatagramSocket socket) {
        // DATA|<id>|<seq>|<base64>
        String[] parts = msg.split("\\|", 4);
        if (parts.length < 4) {
            append("DATA mal formado desde " + from(dp));
            send(socket, dp, "ACK|ERROR|DATA|MALFORMED");
            return;
        }
        String id = parts[1].trim();
        String seqStr = parts[2].trim();
        String b64 = parts[3];

        Transfer t = transfers.get(id);
        if (t == null) {
            append("DATA recibido para id desconocido: " + id);
            send(socket, dp, "ACK|ERROR|DATA|UNKNOWN_ID");
            return;
        }

        long seq;
        try {
            seq = Long.parseLong(seqStr);
        } catch (NumberFormatException e) {
            append("Seq inválido en DATA: " + seqStr);
            send(socket, dp, "ACK|" + id + "|ERROR|SEQ");
            return;
        }

        if (seq != t.expectedSeq) {
            send(socket, dp, "ACK|" + id + "|" + (t.expectedSeq - 1));
            return;
        }

        try {
            byte[] chunk = Base64.getDecoder().decode(b64);
            t.out.write(chunk);
            t.received += chunk.length;
            t.expectedSeq++;
            send(socket, dp, "ACK|" + id + "|" + seq);
            if (t.received > t.size) {
                append("Advertencia: recibido más de lo esperado en id=" + id + " (" + t.received + ">" + t.size + ")");
            }
        } catch (IllegalArgumentException | IOException e) {
            append("Error al escribir DATA id=" + id + ": " + e.getMessage());
            send(socket, dp, "ACK|" + id + "|ERROR|WRITE");
        }
    }

    private void handleEnd(String msg, DatagramPacket dp, DatagramSocket socket) {
        // END|<id>
        String[] parts = msg.split("\\|", 2);
        if (parts.length < 2) {
            append("END mal formado desde " + from(dp));
            send(socket, dp, "ACK|ERROR|END|MALFORMED");
            return;
        }
        String id = parts[1].trim();
        Transfer t = transfers.remove(id);
        if (t == null) {
            append("END para id desconocido: " + id);
            send(socket, dp, "ACK|ERROR|END|UNKNOWN_ID");
            return;
        }
        t.safeClose();
        boolean ok = (t.received == t.size);

        append("END id=" + id + " -> " + (ok ? "OK" : "INCOMPLETO (" + t.received + "/" + t.size + " bytes)"));
        send(socket, dp, "ACK|" + id + "|END|" + (ok ? "OK" : "ERROR"));

        if (ok) {
            // Mensaje de éxito + agregar a la lista de archivos
            SwingUtilities.invokeLater(() -> {
                JOptionPane.showMessageDialog(
                        this,
                        "Archivo recibido con éxito:\n" + t.file.getName(),
                        "Transferencia completada",
                        JOptionPane.INFORMATION_MESSAGE
                );
                archivosModel.addElement(t.file.getName() + "  (" + t.size + " bytes)");
            });
        } else {
            SwingUtilities.invokeLater(() -> JOptionPane.showMessageDialog(
                    this,
                    "Archivo INCOMPLETO:\n" + t.file.getName() + "\n(" + t.received + " / " + t.size + " bytes)",
                    "Transferencia incompleta",
                    JOptionPane.WARNING_MESSAGE
            ));
        }
    }

    // === Utilidades ===

    private void abrirSeleccionado() {
        int idx = listaArchivos.getSelectedIndex();
        if (idx < 0) {
            JOptionPane.showMessageDialog(this, "Selecciona un archivo de la lista.");
            return;
        }
        String item = archivosModel.get(idx);
        // El nombre es antes del doble espacio "  (" creado arriba
        int cut = item.indexOf("  (");
        String name = cut > 0 ? item.substring(0, cut) : item;

        File f = new File(SAVE_DIR, name);
        if (!f.exists()) {
            JOptionPane.showMessageDialog(this, "El archivo ya no existe en disco.");
            return;
        }
        abrirArchivo(f);
    }

    private void abrirCarpeta() {
        try {
            if (!SAVE_DIR.exists()) SAVE_DIR.mkdirs();
            if (Desktop.isDesktopSupported()) {
                Desktop.getDesktop().open(SAVE_DIR);
            } else {
                JOptionPane.showMessageDialog(this, "Desktop no soportado en este sistema.");
            }
        } catch (IOException e) {
            JOptionPane.showMessageDialog(this, "No se pudo abrir la carpeta: " + e.getMessage());
        }
    }

    private void abrirArchivo(File f) {
        try {
            if (Desktop.isDesktopSupported()) {
                Desktop.getDesktop().open(f);
            } else {
                JOptionPane.showMessageDialog(this, "Desktop no soportado en este sistema.");
            }
        } catch (IOException e) {
            JOptionPane.showMessageDialog(this, "No se pudo abrir el archivo: " + e.getMessage());
        }
    }

    private void send(DatagramSocket socket, DatagramPacket in, String payload) {
        byte[] data = payload.getBytes(StandardCharsets.UTF_8);
        DatagramPacket out = new DatagramPacket(data, data.length, in.getAddress(), in.getPort());
        try {
            socket.send(out);
        } catch (IOException e) {
            append("Error enviando ACK: " + e.getMessage());
        }
    }

    private void append(String s) {
        String ts = LocalDateTime.now().format(DateTimeFormatter.ofPattern("HH:mm:ss"));
        SwingUtilities.invokeLater(() -> {
            mensajesTxt.append("[" + ts + "] " + s + "\n");
            mensajesTxt.setCaretPosition(mensajesTxt.getDocument().getLength());
        });
    }

    private String from(DatagramPacket dp) {
        return dp.getAddress().getHostAddress() + ":" + dp.getPort();
    }

    private static String sanitizeFilename(String name) {
        name = name.replace("\\", "/");
        int i = name.lastIndexOf('/');
        if (i >= 0) name = name.substring(i + 1);
        return name.replaceAll("[\\\\/:*?\"<>|]", "_");
    }

    private static File uniqueFile(File base) {
        if (!base.exists()) return base;
        String name = base.getName();
        String prefix, ext;
        int dot = name.lastIndexOf('.');
        if (dot > 0) {
            prefix = name.substring(0, dot);
            ext = name.substring(dot);
        } else {
            prefix = name;
            ext = "";
        }
        int n = 1;
        File f;
        do {
            f = new File(base.getParentFile(), prefix + "_" + n + ext);
            n++;
        } while (f.exists());
        return f;
    }

    // === Clase de estado por transferencia ===
    private static class Transfer {
        final String id;
        final File file;
        final long size;
        long received = 0;
        long expectedSeq = 0;
        FileOutputStream out;

        Transfer(String id, File file, long size) {
            this.id = id;
            this.file = file;
            this.size = size;
            try {
                this.out = new FileOutputStream(file);
            } catch (IOException e) {
                throw new RuntimeException("No se pudo abrir archivo destino: " + file.getAbsolutePath(), e);
            }
        }

        void safeClose() {
            if (out != null) {
                try { out.flush(); out.close(); } catch (IOException ignored) {}
            }
        }
    }
}
