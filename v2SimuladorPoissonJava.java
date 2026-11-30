import javax.swing.*;
import java.awt.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.*;
import java.time.temporal.*;
import java.util.*;
import java.util.List;

public class v2SimuladorPoissonJava extends JFrame {
    private static final String ARCHIVO_CSV = "superstore_inventario_limpio.csv";
    private static final int N = 1000; // semanas a simular

    static class RegistroVenta {
        LocalDate fecha;
        String orderId;
        String subCategory;
    }

    private final List<RegistroVenta> filas = new ArrayList<>();
    private final List<String> subcategorias = new ArrayList<>();
    private LocalDate lunesInicio;
    private int totalSemanas;
    private final Random rng = new Random();

    private JComboBox<String> comboSub;
    private JSpinner spinStock;
    private JLabel lblResultados;
    private PanelGrafico panelGrafico;

    public v2SimuladorPoissonJava() {
        super("Simulador de Stock Semanal con Poisson");
        cargarDatosCSV();
        setDefaultCloseOperation(EXIT_ON_CLOSE);

        JPanel controles = new JPanel(new FlowLayout(FlowLayout.LEFT, 12, 8));
        controles.add(new JLabel("Producto:"));
        comboSub = new JComboBox<>(subcategorias.toArray(new String[0]));
        comboSub.setSelectedItem("Paper");
        comboSub.addActionListener(e -> ejecutarSimulacion());
        controles.add(comboSub);

        controles.add(new JLabel("Stock semanal (S = pedidos que puedes atender):"));
        spinStock = new JSpinner(new SpinnerNumberModel(6, 0, 100, 1));
        spinStock.addChangeListener(e -> ejecutarSimulacion());
        controles.add(spinStock);

        JButton btnSugerir = new JButton("Sugerir stock (95%)");
        btnSugerir.addActionListener(e -> sugerirStock());
        controles.add(btnSugerir);

        JButton btnSimular = new JButton("Simular de nuevo");
        btnSimular.addActionListener(e -> ejecutarSimulacion());
        controles.add(btnSimular);

        lblResultados = new JLabel(" ");
        lblResultados.setBorder(BorderFactory.createEmptyBorder(4, 14, 8, 14));

        JPanel arriba = new JPanel(new BorderLayout());
        arriba.add(controles, BorderLayout.NORTH);
        arriba.add(lblResultados, BorderLayout.SOUTH);

        panelGrafico = new PanelGrafico();
        panelGrafico.setPreferredSize(new Dimension(820, 355));

        add(arriba, BorderLayout.NORTH);
        add(panelGrafico, BorderLayout.CENTER);

        ejecutarSimulacion();
        pack();
        setLocationRelativeTo(null);
    }

    // ---------- DATOS REALES ----------
    private void cargarDatosCSV() {
        Set<String> setSub = new TreeSet<>();
        LocalDate minF = LocalDate.MAX, maxF = LocalDate.MIN;
        try (BufferedReader br = new BufferedReader(
                new InputStreamReader(new FileInputStream(ARCHIVO_CSV), StandardCharsets.UTF_8))) {
            br.readLine(); // saltamos el encabezado
            String linea;
            while ((linea = br.readLine()) != null) {
                if (linea.trim().isEmpty()) continue;
                // separa por comas, ignorando las que están dentro de comillas (Product Name)
                String[] c = linea.split(",(?=(?:[^\"]*\"[^\"]*\")*[^\"]*$)");
                RegistroVenta rv = new RegistroVenta();
                rv.fecha = LocalDate.parse(c[0].trim());   // Order Date
                rv.orderId = c[3].trim();                  // Order ID
                rv.subCategory = c[7].trim();              // Sub-Category
                filas.add(rv);
                setSub.add(rv.subCategory);
                if (rv.fecha.isBefore(minF)) minF = rv.fecha;
                if (rv.fecha.isAfter(maxF)) maxF = rv.fecha;
            }
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this, "No se encontró el archivo CSV: " + ex.getMessage());
            System.exit(1);
        }
        subcategorias.addAll(setSub);
        lunesInicio = minF.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        LocalDate lunesFin = maxF.with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY));
        totalSemanas = (int) ChronoUnit.WEEKS.between(lunesInicio, lunesFin) + 1;
    }

    // Pedidos distintos que hubo en cada semana real para un producto
    private int[] pedidosPorSemana(String subcategoria) {
        List<Set<String>> ordenesSem = new ArrayList<>();
        for (int i = 0; i < totalSemanas; i++) ordenesSem.add(new HashSet<>());
        for (RegistroVenta rv : filas) {
            if (rv.subCategory.equals(subcategoria)) {
                int idx = (int) ChronoUnit.WEEKS.between(lunesInicio, rv.fecha);
                ordenesSem.get(idx).add(rv.orderId);
            }
        }
        int[] c = new int[totalSemanas];
        for (int i = 0; i < totalSemanas; i++) c[i] = ordenesSem.get(i).size();
        return c;
    }

    private static double media(int[] c) {
        double suma = 0;
        for (int x : c) suma += x;
        return suma / c.length;
    }

    private static double varianza(int[] c) {
        double m = media(c), suma = 0;
        for (int x : c) suma += (x - m) * (x - m);
        return suma / (c.length - 1);
    }

    private static int maximo(int[] c) {
        return Arrays.stream(c).max().getAsInt();
    }

    // ---------- POISSON ----------
    // Probabilidad de exactamente k pedidos
    private static double poissonPMF(int k, double lam) {
        double prob = Math.exp(-lam);
        for (int i = 1; i <= k; i++) prob = prob * lam / i;
        return prob;
    }

    // Probabilidad de tener s pedidos o menos (suma de 0 hasta s)
    private static double poissonCDF(int s, double lam) {
        double suma = 0;
        for (int k = 0; k <= s; k++) suma += poissonPMF(k, lam);
        return suma;
    }

    // Proceso de Poisson: la espera entre un pedido y el siguiente es exponencial con tasa λ.
    // Vamos sumando esperas y contamos cuántos pedidos llegan antes de que acabe la semana (tiempo = 1).
    private int generarDemandaPoisson(double lam) {
        int pedidos = 0;
        double tiempo = -Math.log(1 - rng.nextDouble()) / lam;   // espera hasta el primer pedido
        while (tiempo <= 1.0) {
            pedidos++;
            tiempo += -Math.log(1 - rng.nextDouble()) / lam;     // espera hasta el siguiente
        }
        return pedidos;
    }

    private void sugerirStock() {
        double lam = media(pedidosPorSemana((String) comboSub.getSelectedItem()));
        int k = 0;
        while (poissonCDF(k, lam) < 0.95) k++;
        spinStock.setValue(k);
    }

    // ---------- SIMULACIÓN ----------
    private void ejecutarSimulacion() {
        int stockS = (int) spinStock.getValue();

        // 1) Datos reales -> λ y dispersión (en Poisson, varianza ÷ media ≈ 1)
        int[] real = pedidosPorSemana((String) comboSub.getSelectedItem());
        double lam = media(real);
        double dispersion = varianza(real) / lam;
        double margen = 1.96 * Math.sqrt(2.0 / (real.length - 1));
        // Se usan códigos HTML (&aacute; = á) para que se vea bien sin importar la codificación del archivo
        String veredicto = "compatible con Poisson";
        if (dispersion > 1 + margen) veredicto = "m&aacute;s variable que Poisson";
        if (dispersion < 1 - margen) veredicto = "m&aacute;s estable que Poisson";

        // 2) Simulamos N semanas con demanda Poisson(λ)
        int[] sim = new int[N];
        int cubiertasSim = 0;
        for (int i = 0; i < N; i++) {
            sim[i] = generarDemandaPoisson(lam);
            if (sim[i] <= stockS) cubiertasSim++;
        }

        // 3) En cuántas semanas reales el stock sí alcanzaba
        int cubiertasReal = 0;
        for (int x : real) if (x <= stockS) cubiertasReal++;

        // 4) Todo en % de semanas para poder compararlo en un solo gráfico
        int limite = Math.max(Math.max(maximo(sim), maximo(real)), (int) Math.ceil(lam + 4 * Math.sqrt(lam) + 3));
        double[] pctSim = new double[limite + 1];
        double[] pctTeo = new double[limite + 1];
        double[] pctReal = new double[limite + 1];
        for (int d : sim) pctSim[d] += 100.0 / N;
        for (int d : real) pctReal[d] += 100.0 / real.length;
        for (int k = 0; k <= limite; k++) pctTeo[k] = poissonPMF(k, lam) * 100.0;

        // &#955; = λ   &#247; = ÷   &#8594; = →   &middot; = ·
        lblResultados.setText(String.format(
                "<html>Demanda real (&#955;): <b>%.2f</b> pedidos por semana<br>"
                        + "Dispersi&oacute;n (varianza &#247; media): <b>%.2f</b> &#8594; %s<br>"
                        + "Con S = %d te alcanza en: <b>%.1f%%</b> de semanas simuladas &middot; "
                        + "<b>%.1f%%</b> seg&uacute;n la f&oacute;rmula &middot; <b>%.1f%%</b> de las semanas reales</html>",
                lam, dispersion, veredicto, stockS,
                cubiertasSim * 100.0 / N, poissonCDF(stockS, lam) * 100.0, cubiertasReal * 100.0 / real.length));

        panelGrafico.actualizar(pctSim, pctTeo, pctReal, stockS);
    }

    // ---------- GRÁFICO ----------
    static class PanelGrafico extends JPanel {
        private double[] pctSim, pctTeo, pctReal;
        private int stockS;

        void actualizar(double[] sim, double[] teo, double[] real, int s) {
            pctSim = sim; pctTeo = teo; pctReal = real; stockS = s;
            repaint();
        }

        @Override
        protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (pctSim == null) return;
            Graphics2D g2 = (Graphics2D) g;
            g2.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);

            int izq = 55, der = 20, sup = 55, inf = 45;
            int w = getWidth() - izq - der, h = getHeight() - sup - inf;
            int cols = pctSim.length;

            // Altura máxima del eje Y (múltiplo de 5%)
            double max = 0;
            for (int k = 0; k < cols; k++) max = Math.max(max, Math.max(pctSim[k], Math.max(pctTeo[k], pctReal[k])));
            int techo = ((int) (max / 5) + 1) * 5;

            // Líneas guía
            g2.setFont(new Font("SansSerif", Font.PLAIN, 11));
            for (int v = 0; v <= techo; v += 5) {
                int y = sup + h - v * h / techo;
                g2.setColor(new Color(230, 233, 238));
                g2.drawLine(izq, y, izq + w, y);
                g2.setColor(Color.DARK_GRAY);
                g2.drawString(v + "%", 14, y + 4);
            }
            g2.drawString("% de semanas", 14, sup - 12);

            // Barras simuladas (azul = alcanza, rojo = falta) y puntos de las líneas
            double ancho = (double) w / cols;
            int[] xs = new int[cols], yTeo = new int[cols], yReal = new int[cols];
            for (int k = 0; k < cols; k++) {
                int x = izq + (int) (k * ancho);
                int barW = (int) ancho - 6;
                int barH = (int) (pctSim[k] / techo * h);
                g2.setColor(k <= stockS ? new Color(37, 99, 235) : new Color(220, 38, 38));
                g2.fillRect(x + 3, sup + h - barH, barW, barH);

                xs[k] = x + 3 + barW / 2;
                yTeo[k] = sup + h - (int) (pctTeo[k] / techo * h);
                yReal[k] = sup + h - (int) (pctReal[k] / techo * h);

                String t = String.valueOf(k);
                g2.setColor(Color.DARK_GRAY);
                g2.drawString(t, xs[k] - g2.getFontMetrics().stringWidth(t) / 2, sup + h + 16);
            }
            g2.drawString("Pedidos recibidos en una semana", izq + w / 2 - 90, sup + h + 34);

            // Línea de tu stock S
            int xS = izq + (int) (Math.min(stockS + 1, cols) * ancho);
            g2.setColor(new Color(21, 128, 61));
            g2.setStroke(new BasicStroke(2f));
            g2.drawLine(xS, sup - 6, xS, sup + h);
            g2.drawString("S = " + stockS, xS + 4, sup - 8);

            // Curva teórica (naranja) y datos reales (gris)
            g2.setColor(new Color(245, 158, 11));
            g2.drawPolyline(xs, yTeo, cols);
            g2.setColor(new Color(75, 85, 99));
            g2.drawPolyline(xs, yReal, cols);
            for (int k = 0; k < cols; k++) g2.fillOval(xs[k] - 4, yReal[k] - 4, 8, 8);

            // Leyenda
            leyenda(g2, izq, 18, new Color(37, 99, 235), "Simulado: alcanza");
            leyenda(g2, izq + 140, 18, new Color(220, 38, 38), "Simulado: falta");
            leyenda(g2, izq + 265, 18, new Color(245, 158, 11), "Fórmula de Poisson");
            leyenda(g2, izq + 405, 18, new Color(75, 85, 99), "Datos reales");
        }

        private void leyenda(Graphics2D g2, int x, int y, Color c, String texto) {
            g2.setColor(c);
            g2.fillRect(x, y - 9, 12, 12);
            g2.setColor(Color.DARK_GRAY);
            g2.drawString(texto, x + 16, y + 1);
        }
    }

    public static void main(String[] args) {
        try {
            UIManager.setLookAndFeel(UIManager.getSystemLookAndFeelClassName());
        } catch (Exception ignored) {}
        SwingUtilities.invokeLater(() -> new v2SimuladorPoissonJava().setVisible(true));
    }
}