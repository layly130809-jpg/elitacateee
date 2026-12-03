package com.elitacate.dumplings;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.location.Location;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.TextView;

import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.ContextCompat;

import com.google.android.gms.location.FusedLocationProviderClient;
import com.google.android.gms.location.LocationCallback;
import com.google.android.gms.location.LocationRequest;
import com.google.android.gms.location.LocationResult;
import com.google.android.gms.location.LocationServices;
import com.google.android.gms.location.Priority;

import org.json.JSONArray;
import org.json.JSONObject;
import org.osmdroid.config.Configuration;
import org.osmdroid.tileprovider.tilesource.TileSourceFactory;
import org.osmdroid.util.BoundingBox;
import org.osmdroid.util.GeoPoint;
import org.osmdroid.views.MapView;
import org.osmdroid.views.overlay.Marker;
import org.osmdroid.views.overlay.Polyline;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends AppCompatActivity {

    // El Itacate VdC, C. Ote. 31 #367, Providencia, Xico
    private static final GeoPoint DESTINO = new GeoPoint(19.2841718, -98.9228052);

    private WebView web;
    private View panelMapa;
    private Button tabMenu, tabMapa;
    private MapView mapa;
    private TextView tvDistancia, tvDetalle;
    private FusedLocationProviderClient fused;
    private LocationCallback callback;
    private boolean escuchando = false;

    private Marker pinYo;
    private Polyline rutaBorde, rutaLinea;
    private List<GeoPoint> puntosRuta = null;
    private GeoPoint ultimaRuta = null;
    private GeoPoint miPosicion = null;
    private boolean primerAjuste = true;
    private boolean pidiendoRuta = false;

    private final ExecutorService hilo = Executors.newSingleThreadExecutor();
    private final Handler ui = new Handler(Looper.getMainLooper());

    private final ActivityResultLauncher<String[]> pedirPermisos =
            registerForActivityResult(new ActivityResultContracts.RequestMultiplePermissions(), r -> {
                if (r.containsValue(true)) iniciarUbicacion();
                else {
                    tvDistancia.setText("—");
                    tvDetalle.setText("Activa el permiso de ubicación para ver cuánto te falta.");
                }
            });

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Configuration.getInstance().setUserAgentValue(getPackageName());
        setContentView(R.layout.activity_main);

        web = findViewById(R.id.web);
        panelMapa = findViewById(R.id.panelMapa);
        tabMenu = findViewById(R.id.tabMenu);
        tabMapa = findViewById(R.id.tabMapa);
        mapa = findViewById(R.id.mapa);
        tvDistancia = findViewById(R.id.tvDistancia);
        tvDetalle = findViewById(R.id.tvDetalle);
        fused = LocationServices.getFusedLocationProviderClient(this);

        // --- Menú (la página, dentro de la app) ---
        WebSettings ws = web.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest req) {
                Uri u = req.getUrl();
                if ("file".equals(u.getScheme())) return false;
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, u));
                } catch (Exception e) {
                    // no hay app que lo abra
                }
                return true;
            }
        });
        web.loadUrl("file:///android_asset/menu.html");

        // --- Mapa estilo DiDi ---
        mapa.setTileSource(TileSourceFactory.MAPNIK);
        mapa.setMultiTouchControls(true);
        mapa.getController().setZoom(16.0);
        mapa.getController().setCenter(DESTINO);
        mapa.getOverlays().add(crearPin(DESTINO, "El Itacate VdC"));

        // Punto azul con borde blanco = tu posición
        pinYo = new Marker(mapa);
        GradientDrawable punto = new GradientDrawable();
        punto.setShape(GradientDrawable.OVAL);
        punto.setColor(Color.parseColor("#2563EB"));
        punto.setStroke(dp(3), Color.WHITE);
        punto.setSize(dp(22), dp(22));
        pinYo.setIcon(punto);
        pinYo.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_CENTER);
        pinYo.setInfoWindow(null);

        callback = new LocationCallback() {
            @Override
            public void onLocationResult(LocationResult r) {
                Location l = r.getLastLocation();
                if (l != null) actualizar(new GeoPoint(l.getLatitude(), l.getLongitude()));
            }
        };

        findViewById(R.id.btnComoLlegar).setOnClickListener(v -> abrirNavegacion());
        findViewById(R.id.btnCentrar).setOnClickListener(v -> ajustar());

        // --- Pestañas ---
        tabMenu.setOnClickListener(v -> mostrarMenu());
        tabMapa.setOnClickListener(v -> mostrarMapa());
        mostrarMenu();

        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (panelMapa.getVisibility() == View.VISIBLE) {
                    mostrarMenu();
                } else if (web.canGoBack()) {
                    web.goBack();
                } else {
                    setEnabled(false);
                    getOnBackPressedDispatcher().onBackPressed();
                }
            }
        });
    }

    private int dp(int v) {
        return (int) (v * getResources().getDisplayMetrics().density);
    }

    private void mostrarMenu() {
        web.setVisibility(View.VISIBLE);
        panelMapa.setVisibility(View.GONE);
        tabMenu.setAlpha(1f);
        tabMapa.setAlpha(0.5f);
        detenerUbicacion();
    }

    private void mostrarMapa() {
        web.setVisibility(View.GONE);
        panelMapa.setVisibility(View.VISIBLE);
        tabMenu.setAlpha(0.5f);
        tabMapa.setAlpha(1f);
        mapa.invalidate();
        iniciarUbicacion();
    }

    private boolean tienePermiso() {
        return ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    @SuppressLint("MissingPermission")
    private void iniciarUbicacion() {
        if (!tienePermiso()) {
            pedirPermisos.launch(new String[]{
                    Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION});
            return;
        }
        if (escuchando) return;
        escuchando = true;
        LocationRequest req = new LocationRequest.Builder(Priority.PRIORITY_HIGH_ACCURACY, 5000)
                .setMinUpdateDistanceMeters(10)
                .build();
        fused.requestLocationUpdates(req, callback, Looper.getMainLooper());
        fused.getLastLocation().addOnSuccessListener(l -> {
            if (l != null) actualizar(new GeoPoint(l.getLatitude(), l.getLongitude()));
        });
    }

    private void detenerUbicacion() {
        if (escuchando) {
            fused.removeLocationUpdates(callback);
            escuchando = false;
        }
    }

    private void actualizar(GeoPoint yo) {
        miPosicion = yo;
        if (!mapa.getOverlays().contains(pinYo)) mapa.getOverlays().add(pinYo);
        pinYo.setPosition(yo);
        if (puntosRuta == null) {
            double km = yo.distanceToAsDouble(DESTINO) / 1000.0;
            tvDistancia.setText(String.format(Locale.getDefault(), "%.1f km", km));
            tvDetalle.setText("en línea recta · calculando ruta…");
        }
        if (ultimaRuta == null || yo.distanceToAsDouble(ultimaRuta) > 150) pedirRuta(yo);
        mapa.invalidate();
    }

    private void pedirRuta(GeoPoint yo) {
        if (pidiendoRuta) return;
        pidiendoRuta = true;
        ultimaRuta = yo;
        final double recta = yo.distanceToAsDouble(DESTINO) / 1000.0;
        hilo.execute(() -> {
            try {
                String url = "https://router.project-osrm.org/route/v1/driving/"
                        + yo.getLongitude() + "," + yo.getLatitude() + ";"
                        + DESTINO.getLongitude() + "," + DESTINO.getLatitude()
                        + "?overview=full&geometries=geojson";
                HttpURLConnection c = (HttpURLConnection) new URL(url).openConnection();
                c.setConnectTimeout(10000);
                c.setReadTimeout(10000);
                StringBuilder sb = new StringBuilder();
                try (BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream()))) {
                    String linea;
                    while ((linea = r.readLine()) != null) sb.append(linea);
                }
                JSONObject ruta = new JSONObject(sb.toString()).getJSONArray("routes").getJSONObject(0);
                JSONArray coords = ruta.getJSONObject("geometry").getJSONArray("coordinates");
                List<GeoPoint> puntos = new ArrayList<>();
                for (int i = 0; i < coords.length(); i++) {
                    JSONArray p = coords.getJSONArray(i);
                    puntos.add(new GeoPoint(p.getDouble(1), p.getDouble(0)));
                }
                final double km = ruta.getDouble("distance") / 1000.0;
                final long min = Math.round(ruta.getDouble("duration") / 60.0);
                ui.post(() -> {
                    pidiendoRuta = false;
                    dibujarRuta(puntos);
                    tvDistancia.setText(String.format(Locale.getDefault(), "%.1f km", km));
                    tvDetalle.setText(min + " min en auto");
                });
            } catch (Exception e) {
                // Sin internet o sin ruta: línea recta
                List<GeoPoint> linea = new ArrayList<>();
                linea.add(yo);
                linea.add(DESTINO);
                ui.post(() -> {
                    pidiendoRuta = false;
                    dibujarRuta(linea);
                    tvDistancia.setText(String.format(Locale.getDefault(), "%.1f km", recta));
                    tvDetalle.setText("en línea recta");
                });
            }
        });
    }

    private void dibujarRuta(List<GeoPoint> puntos) {
        if (rutaBorde != null) {
            mapa.getOverlays().remove(rutaBorde);
            mapa.getOverlays().remove(rutaLinea);
        }
        rutaBorde = new Polyline();
        rutaBorde.setPoints(puntos);
        rutaBorde.getOutlinePaint().setColor(Color.WHITE);
        rutaBorde.getOutlinePaint().setStrokeWidth(dp(9));
        rutaLinea = new Polyline();
        rutaLinea.setPoints(puntos);
        rutaLinea.getOutlinePaint().setColor(Color.parseColor("#9E2A2B"));
        rutaLinea.getOutlinePaint().setStrokeWidth(dp(5));
        mapa.getOverlays().add(0, rutaBorde);
        mapa.getOverlays().add(1, rutaLinea);
        puntosRuta = puntos;
        if (primerAjuste) {
            primerAjuste = false;
            ajustar();
        }
        mapa.invalidate();
    }

    // Encuadra tu posición y el local (también lo hace el botón redondo)
    private void ajustar() {
        List<GeoPoint> pts = new ArrayList<>();
        if (puntosRuta != null) pts.addAll(puntosRuta);
        else {
            pts.add(DESTINO);
            if (miPosicion != null) pts.add(miPosicion);
        }
        if (pts.size() < 2) {
            mapa.getController().animateTo(DESTINO);
            return;
        }
        mapa.zoomToBoundingBox(BoundingBox.fromGeoPoints(pts), true, dp(60));
    }

    private void abrirNavegacion() {
        String destino = DESTINO.getLatitude() + "," + DESTINO.getLongitude();
        try {
            Intent i = new Intent(Intent.ACTION_VIEW, Uri.parse("google.navigation:q=" + destino + "&mode=d"));
            i.setPackage("com.google.android.apps.maps");
            startActivity(i);
        } catch (Exception e) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW,
                        Uri.parse("https://www.google.com/maps/dir/?api=1&destination=" + destino)));
            } catch (Exception ignorar) {
                // sin navegador
            }
        }
    }

    private Marker crearPin(GeoPoint punto, String titulo) {
        Marker m = new Marker(mapa);
        m.setPosition(punto);
        m.setTitle(titulo);
        m.setAnchor(Marker.ANCHOR_CENTER, Marker.ANCHOR_BOTTOM);
        return m;
    }

    @Override
    protected void onResume() {
        super.onResume();
        mapa.onResume();
        if (panelMapa.getVisibility() == View.VISIBLE && tienePermiso()) iniciarUbicacion();
    }

    @Override
    protected void onPause() {
        super.onPause();
        mapa.onPause();
        detenerUbicacion();
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        hilo.shutdown();
    }
}
