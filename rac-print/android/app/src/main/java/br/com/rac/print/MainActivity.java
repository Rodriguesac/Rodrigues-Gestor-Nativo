package br.com.rac.print;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.pdf.PdfDocument;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.view.View;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.Spinner;
import android.widget.TextView;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

public class MainActivity extends Activity {
    private static final int PICK_FILE = 110;
    private static final int MAX_BYTES = 15 * 1024 * 1024;
    private EditText ip, token, receipt;
    private android.widget.CheckBox usbMode, narrow, poster;
    private android.content.BroadcastReceiver usbReceiver;
    private TextView fileName, connectionStatus, jobStatus;
    private Spinner copies, posterStep, posterPause;
    private EditText pageRange, pagePause;
    private android.widget.ImageView preview;
    private TextView previewLabel;
    private Button prevPage,nextPage,viewPage;
    private int previewPage=0, previewCount=0, previewGeneration=0;
    private Bitmap previewBitmap;
    private boolean printing=false;
    private static final int[] BLOCK_PAUSES={20,30,45,60,90,120};
    private Uri selectedFile;
    private final ExecutorService worker = Executors.newSingleThreadExecutor();

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        setContentView(R.layout.activity_main);
        ip = findViewById(R.id.ip);
        token = findViewById(R.id.token);
        receipt = findViewById(R.id.receipt);
        fileName = findViewById(R.id.fileName);
        connectionStatus = findViewById(R.id.connectionStatus);
        jobStatus = findViewById(R.id.jobStatus);
        copies = findViewById(R.id.copies);
        copies.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,
                new String[]{"1", "2", "3"}));
        android.content.SharedPreferences settings = getSharedPreferences("rac_print_settings", MODE_PRIVATE);
        usbMode = findViewById(R.id.usbMode);
        narrow = findViewById(R.id.narrow);
        poster=findViewById(R.id.poster);
        posterStep=findViewById(R.id.posterStep);
        posterPause=findViewById(R.id.posterPause);
        posterStep.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,new String[]{"20 cm","10 cm"}));
        posterPause.setAdapter(new ArrayAdapter<>(this, android.R.layout.simple_spinner_dropdown_item,new String[]{"20 segundos","30 segundos","45 segundos","60 segundos","90 segundos","120 segundos"}));
        pageRange=findViewById(R.id.pageRange);
        pagePause=findViewById(R.id.pagePause);
        pagePause.setText(String.valueOf(settings.getInt("page_pause",60)));
        preview=findViewById(R.id.preview);
        previewLabel=findViewById(R.id.previewLabel);
        prevPage=findViewById(R.id.prevPage);
        nextPage=findViewById(R.id.nextPage);
        viewPage=findViewById(R.id.viewPage);
        prevPage.setOnClickListener(v->loadPreview(previewPage-1));
        nextPage.setOnClickListener(v->loadPreview(previewPage+1));
        viewPage.setOnClickListener(v->openPreview());
        findViewById(R.id.onlyPage).setOnClickListener(v->{if(previewCount>0)pageRange.setText(String.valueOf(previewPage+1));});
        findViewById(R.id.allPages).setOnClickListener(v->pageRange.setText(""));
        refreshPreviewControls();
        poster.setChecked(settings.getBoolean("poster",false));
        posterStep.setSelection(settings.getInt("poster_mm",200)==100?1:0);
        for(int i=0;i<BLOCK_PAUSES.length;i++)if(BLOCK_PAUSES[i]==settings.getInt("poster_pause",20))posterPause.setSelection(i);
        usbMode.setChecked(settings.getBoolean("usb", true));
        narrow.setChecked(settings.getBoolean("narrow", false));
        usbMode.setOnCheckedChangeListener((b,v) -> saveConnection());
        narrow.setOnCheckedChangeListener((b,v) -> saveConnection());
        usbReceiver = new android.content.BroadcastReceiver() {
            @Override public void onReceive(android.content.Context c, Intent i) {
                if (BematechUsb.PERMISSION.equals(i.getAction())) {
                    connectionStatus.setText(BematechUsb.ready(MainActivity.this) ?
                        "Bematech USB autorizada. Toque em Imprimir cupom de teste." : "Acesso USB não autorizado.");
                }
            }
        };
        android.content.IntentFilter filter = new android.content.IntentFilter(BematechUsb.PERMISSION);
        if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(usbReceiver, filter, android.content.Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(usbReceiver, filter);
        // Migração da v0.1.1 para que o serviço Android encontre a conexão existente.
        ip.setText(settings.getString("ip", getPreferences(MODE_PRIVATE).getString("ip", "")));
        token.setText(settings.getString("token", getPreferences(MODE_PRIVATE).getString("token", "")));
        findViewById(R.id.selectFile).setOnClickListener(v -> chooseFile());
        findViewById(R.id.connect).setOnClickListener(v -> runCheck());
        findViewById(R.id.openPrintSettings).setOnClickListener(v -> {
            saveConnection();
            startActivity(new Intent("android.settings.ACTION_PRINT_SETTINGS"));
        });
        findViewById(R.id.print).setOnClickListener(v -> print(false));
        findViewById(R.id.test).setOnClickListener(v -> print(true));
        acceptIntent(getIntent());
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        acceptIntent(intent);
    }

    private void chooseFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_MIME_TYPES,
                new String[]{"application/pdf", "image/png", "image/jpeg", "image/webp", "text/plain"});
        startActivityForResult(intent, PICK_FILE);
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode == PICK_FILE && resultCode == RESULT_OK && data != null) {
            setDocument(data.getData());
        }
    }

    private void acceptIntent(Intent intent) {
        if (intent == null) return;
        if (Intent.ACTION_SEND.equals(intent.getAction())) {
            Uri uri = intent.getParcelableExtra(Intent.EXTRA_STREAM);
            if (uri != null) setDocument(uri);
            else {
                CharSequence txt = intent.getCharSequenceExtra(Intent.EXTRA_TEXT);
                if (txt != null) { selectedFile = null; clearPreview(); pageRange.setText(""); fileName.setText("Texto compartilhado"); receipt.setText(txt); }
            }
        } else if (Intent.ACTION_VIEW.equals(intent.getAction())) {
            setDocument(intent.getData());
        }
    }

    private void setDocument(Uri uri) {
        if (uri == null) return;
        selectedFile = uri;
        fileName.setText(displayName(uri));
        jobStatus.setText("Documento selecionado. Carregando visualização...");
        clearPreview(); pageRange.setText(""); loadPreview(0);
    }

    private void clearPreview(){
        previewGeneration++; previewPage=0;previewCount=0;
        preview.setImageDrawable(null);previewBitmap=null;
        previewLabel.setText("Nenhum documento visualizado");
        refreshPreviewControls();
    }
    private void refreshPreviewControls(){
        prevPage.setEnabled(!printing&&previewPage>0);
        nextPage.setEnabled(!printing&&previewPage+1<previewCount);
        viewPage.setEnabled(!printing&&previewBitmap!=null);
        findViewById(R.id.onlyPage).setEnabled(!printing&&previewCount>0);
    }
    private void loadPreview(int index){
        if(selectedFile==null||printing||index<0||(previewCount>0&&index>=previewCount))return;
        final Uri uri=selectedFile; final int generation=++previewGeneration;
        previewLabel.setText("Carregando página...");
        prevPage.setEnabled(false);nextPage.setEnabled(false);viewPage.setEnabled(false);
        findViewById(R.id.onlyPage).setEnabled(false);
        worker.execute(()->{
            java.io.File temp=null;Bitmap bitmap=null;
            try {
                temp=java.io.File.createTempFile("rac-preview-", ".pdf",getCacheDir());
                try(java.io.FileOutputStream out=new java.io.FileOutputStream(temp)){out.write(toPdf(uri));}
                int total;
                try(android.graphics.pdf.PdfRenderer renderer=new android.graphics.pdf.PdfRenderer(android.os.ParcelFileDescriptor.open(temp,android.os.ParcelFileDescriptor.MODE_READ_ONLY))){
                    total=renderer.getPageCount();
                    if(index>=total)throw new Exception("Página inexistente.");
                    try(android.graphics.pdf.PdfRenderer.Page page=renderer.openPage(index)){
                        float scale=Math.min(576f/page.getWidth(),11000f/page.getHeight());
                        int pw=Math.max(1,(int)Math.ceil(page.getWidth()*scale)),ph=Math.max(1,(int)Math.ceil(page.getHeight()*scale));
                        bitmap=Bitmap.createBitmap(pw,ph,Bitmap.Config.ARGB_8888);bitmap.eraseColor(Color.WHITE);
                        android.graphics.Matrix matrix=new android.graphics.Matrix();matrix.setScale(scale,scale);
                        page.render(bitmap,null,matrix,android.graphics.pdf.PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
                    }
                }
                final Bitmap rendered=bitmap;final int pages=total;
                runOnUiThread(()->{
                    if(isDestroyed()||generation!=previewGeneration){rendered.recycle();return;}
                    previewBitmap=rendered;preview.setImageBitmap(rendered);previewPage=index;previewCount=pages;
                    previewLabel.setText("Página "+(index+1)+" de "+pages);jobStatus.setText("Documento pronto para impressão");refreshPreviewControls();
                });
            }catch(Exception ex){
                if(bitmap!=null)bitmap.recycle();
                runOnUiThread(()->{if(!isDestroyed()&&generation==previewGeneration){previewLabel.setText("Não foi possível visualizar: "+ex.getMessage());refreshPreviewControls();}});
            }finally{if(temp!=null)temp.delete();}
        });
    }
    private void openPreview(){
        if(previewBitmap==null)return;
        android.widget.ScrollView scroll=new android.widget.ScrollView(this);
        android.widget.ImageView image=new android.widget.ImageView(this);
        image.setAdjustViewBounds(true); image.setScaleType(android.widget.ImageView.ScaleType.FIT_CENTER);
        image.setImageBitmap(previewBitmap);
        scroll.addView(image,new android.widget.ScrollView.LayoutParams(-1,-2));
        new android.app.AlertDialog.Builder(this).setTitle("Página "+(previewPage+1)+" de "+previewCount)
            .setView(scroll).setPositiveButton("Fechar",null).show();
    }
    private int readPagePause(){
        String value=pagePause.getText().toString().trim();
        if(value.isEmpty())return 60;
        try{int n=Integer.parseInt(value);if(n>=0&&n<=300)return n;}catch(NumberFormatException ignored){}
        throw new IllegalArgumentException("Intervalo entre páginas: 0 a 300 segundos.");
    }
    private void setPrinting(boolean active){
        printing=active;
        for(int id:new int[]{R.id.print,R.id.test,R.id.selectFile,R.id.pageRange,R.id.pagePause,R.id.poster,R.id.posterStep,R.id.posterPause,R.id.copies,R.id.usbMode,R.id.narrow,R.id.allPages})
            findViewById(id).setEnabled(!active);
        refreshPreviewControls();
    }

    private String displayName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri,
                new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) return cursor.getString(0);
        } catch (Exception ignored) { }
        return "Documento recebido";
    }

    private void saveConnection() {
        getSharedPreferences("rac_print_settings", MODE_PRIVATE).edit()
                .putBoolean("usb", usbMode.isChecked()).putBoolean("narrow", narrow.isChecked())
                .putBoolean("poster",poster.isChecked()).putInt("poster_mm",posterStep.getSelectedItemPosition()==1?100:200)
                .putInt("poster_pause",BLOCK_PAUSES[Math.max(0,posterPause.getSelectedItemPosition())])
                .putInt("page_pause",safePagePause())
                .putString("ip", ip.getText().toString().trim())
                .putString("token", token.getText().toString().trim()).apply();
    }

    private int safePagePause(){try{return readPagePause();}catch(Exception ignored){return 60;}}
    private String serverUrl() {
        String host = ip.getText().toString().trim();
        if (host.startsWith("http://")) host = host.substring(7);
        if (host.startsWith("https://")) throw new IllegalArgumentException("Use o IP local informado pelo receptor, sem https.");
        if (host.contains("/")) host = host.split("/", 2)[0];
        String[] ipPort = host.split(":", -1);
        if (ipPort.length > 2) throw new IllegalArgumentException("Endereço inválido.");
        String[] octets = ipPort[0].split("\\.", -1);
        if (octets.length != 4) throw new IllegalArgumentException("Digite o IP local do computador.");
        int[] x = new int[4];
        for (int i = 0; i < 4; i++) {
            if (!octets[i].matches("[0-9]{1,3}")) throw new IllegalArgumentException("IP inválido.");
            x[i] = Integer.parseInt(octets[i]);
            if (x[i] > 255) throw new IllegalArgumentException("IP inválido.");
        }
        boolean privateIP = x[0] == 10 || (x[0] == 172 && x[1] >= 16 && x[1] <= 31)
                || (x[0] == 192 && x[1] == 168) || (x[0] == 169 && x[1] == 254);
        if (!privateIP) throw new IllegalArgumentException("Somente IP de rede local. Não envie documentos pela internet.");
        int port = 8765;
        if (ipPort.length == 2) {
            try { port = Integer.parseInt(ipPort[1]); } catch (NumberFormatException ex) { throw new IllegalArgumentException("Porta inválida."); }
            if (port < 1 || port > 65535) throw new IllegalArgumentException("Porta inválida.");
        }
        if (token.getText().toString().trim().length() < 16) throw new IllegalArgumentException("Digite a chave do receptor do PC.");
        return "http://" + ipPort[0] + ":" + port;
    }

    private void runCheck() {
        saveConnection();
        if (usbMode.isChecked()) {
            android.hardware.usb.UsbDevice d = BematechUsb.device(this);
            if (d == null) { connectionStatus.setText("Conecte a Bematech via OTG."); return; }
            if (!BematechUsb.ready(this)) { BematechUsb.request(this,d); return; }
            connectionStatus.setText("Bematech USB autorizada. Faça o teste.");
            return;
        }
        String base, secret;
        try { base = serverUrl(); secret = token.getText().toString().trim(); }
        catch (Exception e) { connectionStatus.setText(e.getMessage()); return; }
        connectionStatus.setText("Conectando...");
        worker.execute(() -> {
            try {
                JSONObject json = request(base + "/status", "GET", secret, null, null, 1);
                String printer = json.optString("printer", "Impressora do Windows");
                show(connectionStatus, "Conectado ✓  " + printer);
            } catch (Exception e) { show(connectionStatus, "Falha: " + e.getMessage()); }
        });
    }

    private void print(boolean test) {
        if(printing)return;
        final int interval;
        try{interval=readPagePause();}catch(Exception ex){jobStatus.setText(ex.getMessage());return;}
        final String pages=test?"":pageRange.getText().toString().trim();
        if(!test&&!usbMode.isChecked()&&!pages.isEmpty()&&!pages.equalsIgnoreCase("todas")){
            jobStatus.setText("Seleção de páginas disponível no USB direto. Para Wi-Fi, use o menu Imprimir do Android.");return;
        }
        if(!test&&previewCount>0)try{PageSelection.parse(pages,previewCount);}catch(Exception ex){jobStatus.setText(ex.getMessage());return;}
        saveConnection();
        if (usbMode.isChecked()) {
            if (!BematechUsb.ready(this)) { runCheck(); jobStatus.setText("Autorize o USB e toque em imprimir novamente."); return; }
            final Uri file = selectedFile;
            final String text = receipt.getText().toString();
            final int count = copies.getSelectedItemPosition()+1;
            final int width = narrow.isChecked()?384:576;
            if (!test && file==null && text.trim().isEmpty()) { jobStatus.setText("Escolha um documento ou digite um cupom."); return; }
            jobStatus.setText("Imprimindo diretamente pelo USB...");
            setPrinting(true);
            worker.execute(() -> {
                try {
                    if(test) BematechUsb.test(this);
                    else BematechUsb.print(this, file!=null?toPdf(file):receiptToPdf(text),count,width,()->false,s->show(jobStatus,s),pages,interval);
                    show(jobStatus,"Dados enviados à Bematech. Confira o papel.");
                } catch(Exception e) { show(jobStatus,"Falha USB: "+e.getMessage()); }
                finally{runOnUiThread(()->{if(!isDestroyed())setPrinting(false);});}
            });
            return;
        }
        final String base, secret;
        try { base = serverUrl(); secret = token.getText().toString().trim(); }
        catch (Exception e) { jobStatus.setText(e.getMessage()); return; }
        final Uri file = test ? null : selectedFile;
        final String typed = test ? "RAC PRINT - TESTE\nRodrigues Acai e Cia\n------------------------------\nImpressao de teste OK!\n------------------------------"
                : receipt.getText().toString();
        if (file == null && typed.trim().isEmpty()) {
            jobStatus.setText("Escolha um documento ou escreva o cupom.");
            return;
        }
        final int count = copies.getSelectedItemPosition() + 1;
        jobStatus.setText("Preparando impressão...");
        worker.execute(() -> {
            try {
                byte[] pdf = file != null ? toPdf(file) : receiptToPdf(typed);
                if (pdf.length > MAX_BYTES) throw new Exception("Arquivo muito grande (máximo 15 MB).");
                show(jobStatus, "Enviando PDF original ao computador...");
                JSONObject result = request(base + "/print", "POST", secret, pdf, "application/pdf", count);
                String id = result.getString("id");
                show(jobStatus, "Documento recebido; aguardando spooler...");
                for (int i = 0; i < 16; i++) {
                    Thread.sleep(700);
                    JSONObject status = request(base + "/jobs/" + id, "GET", secret, null, null, 1);
                    String state = status.optString("status", "");
                    if ("spooled".equals(state)) {
                        show(jobStatus, "Enviado ao spooler do Windows ✓ (confira a impressão)");
                        return;
                    }
                    if ("error".equals(state)) {
                        show(jobStatus, "Erro no PC: " + status.optString("error", "desconhecido"));
                        return;
                    }
                }
                show(jobStatus, "Recebido pelo PC. Verifique a fila da impressora.");
            } catch (Exception e) {
                show(jobStatus, "Não impresso: " + e.getMessage());
            }
        });
    }

    private JSONObject request(String url, String method, String secret, byte[] body, String mime, int count) throws Exception {
        HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
        try {
            conn.setRequestMethod(method);
            conn.setConnectTimeout(4000);
            conn.setReadTimeout(18000);
            conn.setRequestProperty("X-RAC-Token", secret);
            if (body != null) {
                conn.setDoOutput(true);
                conn.setRequestProperty("Content-Type", mime);
                conn.setRequestProperty("X-Copies", Integer.toString(count));
                conn.setRequestProperty("X-File-Name", "documento.pdf");
                conn.setFixedLengthStreamingMode(body.length);
                try (OutputStream stream = conn.getOutputStream()) { stream.write(body); }
            }
            int code = conn.getResponseCode();
            InputStream response = code >= 400 ? conn.getErrorStream() : conn.getInputStream();
            if (response == null) throw new Exception("Sem resposta HTTP " + code);
            byte[] buf = readLimited(response, 64 * 1024);
            JSONObject obj = new JSONObject(new String(buf, StandardCharsets.UTF_8));
            if (code >= 400) throw new Exception(obj.optString("error", "HTTP " + code));
            return obj;
        } finally { conn.disconnect(); }
    }

    private byte[] toPdf(Uri uri) throws Exception {
        String type = getContentResolver().getType(uri);
        String name = displayName(uri).toLowerCase(Locale.ROOT);
        byte[] data;
        try (InputStream stream = getContentResolver().openInputStream(uri)) {
            if (stream == null) throw new Exception("Não foi possível abrir o arquivo.");
            data = readLimited(stream, MAX_BYTES);
        }
        if (data.length >= 4 && data[0] == '%' && data[1] == 'P' && data[2] == 'D' && data[3] == 'F') return data;
        if (type != null && type.startsWith("image/") || name.endsWith(".jpg") || name.endsWith(".png") || name.endsWith(".webp")) {
            return imageToPdf(data);
        }
        if ("text/plain".equals(type) || name.endsWith(".txt")) {
            return receiptToPdf(new String(data, StandardCharsets.UTF_8));
        }
        throw new Exception("Formato não suportado. Use PDF, JPG, PNG, WEBP ou TXT.");
    }

    private byte[] readLimited(InputStream stream, int limit) throws Exception {
        ByteArrayOutputStream buf = new ByteArrayOutputStream();
        byte[] part = new byte[8192];
        int length, total = 0;
        while ((length = stream.read(part)) != -1) {
            total += length;
            if (total > limit) throw new Exception("Arquivo maior que o limite permitido.");
            buf.write(part, 0, length);
        }
        return buf.toByteArray();
    }

    private byte[] imageToPdf(byte[] data) throws Exception {
        BitmapFactory.Options opts = new BitmapFactory.Options();
        opts.inJustDecodeBounds = true;
        BitmapFactory.decodeByteArray(data, 0, data.length, opts);
        if (opts.outWidth < 1 || opts.outHeight < 1) throw new Exception("Imagem inválida.");
        opts.inSampleSize = 1;
        while (opts.outWidth / opts.inSampleSize > 3000 || opts.outHeight / opts.inSampleSize > 6000) opts.inSampleSize *= 2;
        opts.inJustDecodeBounds = false;
        Bitmap image = BitmapFactory.decodeByteArray(data, 0, data.length, opts);
        if (image == null) throw new Exception("Falha ao abrir imagem.");
        PdfDocument doc = new PdfDocument();
        try {
            int pw = 576;
            float scaledHeight = ((float) image.getHeight()) * (pw - 32) / image.getWidth();
            int ph = Math.max(160, Math.min(6500, (int) Math.ceil(scaledHeight + 32)));
            PdfDocument.Page page = doc.startPage(new PdfDocument.PageInfo.Builder(pw, ph, 1).create());
            page.getCanvas().drawColor(Color.WHITE);
            Paint p = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
            page.getCanvas().drawBitmap(image, null, new android.graphics.RectF(16, 16, pw - 16, Math.min(ph - 16, 16 + scaledHeight)), p);
            doc.finishPage(page);
            ByteArrayOutputStream stream = new ByteArrayOutputStream();
            doc.writeTo(stream);
            return stream.toByteArray();
        } finally { doc.close(); image.recycle(); }
    }

    private byte[] receiptToPdf(String text) throws Exception {
        PdfDocument pdf = new PdfDocument();
        try {
            final int width = 576, pageHeight = 1600, margin = 27, lineHeight = 34;
            Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
            paint.setColor(Color.BLACK);
            paint.setTypeface(android.graphics.Typeface.create("monospace", android.graphics.Typeface.NORMAL));
            paint.setTextSize(25);
            List<String> lines = new ArrayList<>();
            for (String src : text.replace("\r", "").split("\n", -1)) {
                if (src.isEmpty()) { lines.add(""); continue; }
                while (src.length() > 0) {
                    int n = paint.breakText(src, true, width - 2 * margin, null);
                    if (n <= 0) n = 1;
                    lines.add(src.substring(0, n));
                    src = src.substring(n);
                }
            }
            int perPage = (pageHeight - 2 * margin) / lineHeight;
            int pageCount = Math.max(1, (lines.size() + perPage - 1) / perPage);
            if (pageCount > 40) throw new Exception("Cupom longo demais (limite de 40 páginas).");
            for (int pageNumber = 0; pageNumber < pageCount; pageNumber++) {
                int first = pageNumber * perPage;
                int last = Math.min(lines.size(), first + perPage);
                int usedHeight = Math.max(140, Math.min(pageHeight, margin * 2 + (last - first + 1) * lineHeight));
                PdfDocument.Page page = pdf.startPage(new PdfDocument.PageInfo.Builder(width, usedHeight, pageNumber + 1).create());
                Canvas canvas = page.getCanvas();
                canvas.drawColor(Color.WHITE);
                for (int i = first; i < last; i++) {
                    canvas.drawText(lines.get(i), margin, margin + (i - first + 1) * lineHeight, paint);
                }
                pdf.finishPage(page);
            }
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            pdf.writeTo(out);
            return out.toByteArray();
        } finally { pdf.close(); }
    }

    private void show(TextView view, String message) { runOnUiThread(() -> view.setText(message)); }
    @Override protected void onDestroy() { if(usbReceiver!=null) unregisterReceiver(usbReceiver); worker.shutdownNow(); super.onDestroy(); }
}
