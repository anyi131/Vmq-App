package com.google.zxing.activity;

import android.app.ProgressDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.MediaPlayer.OnCompletionListener;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Vibrator;
import android.util.Log;
import android.view.View;
import android.view.SurfaceHolder;
import android.view.SurfaceHolder.Callback;
import android.view.SurfaceView;
import android.widget.TextView;
import android.widget.ImageButton;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import com.google.zxing.BarcodeFormat;
import com.google.zxing.BinaryBitmap;
import com.google.zxing.ChecksumException;
import com.google.zxing.DecodeHintType;
import com.google.zxing.FormatException;
import com.google.zxing.NotFoundException;
import com.google.zxing.Result;
import com.google.zxing.camera.CameraManager;
import com.google.zxing.common.HybridBinarizer;
import com.google.zxing.decoding.CaptureActivityHandler;
import com.google.zxing.decoding.InactivityTimer;
import com.google.zxing.decoding.RGBLuminanceSource;
import com.google.zxing.qrcode.QRCodeReader;
import com.google.zxing.util.BitmapUtil;
import com.google.zxing.util.Constant;
import com.google.zxing.view.ViewfinderView;
import com.shinian.pay.R;
import com.shinian.pay.manager.AppConstants;
import com.shinian.pay.ui.Insets;

import java.io.IOException;
import java.util.Hashtable;
import java.util.Vector;

/**
 * 扫码页（v3.6 全局重构）
 * <p>
 * 相比旧版的关键改动：
 * 1. 自身也校验相机权限 —— 旧版依赖调用方申请，一旦调用方漏掉就直接崩在 openDriver
 * 2. 摄像头预览改为铺满全屏（沉浸），工具栏/闪光灯按钮各自让出状态栏与手势条
 * 3. initCamera / onResume / onPause 全部加异常兜底，任何 ROM 差异只提示不闪退
 * 4. 相册选图加空指针与异常保护
 */
public class CaptureActivity extends AppCompatActivity implements Callback {

    private static final String TAG = "CaptureActivity";
    private static final int REQUEST_CODE_SCAN_GALLERY = 100;
    private static final int REQ_PERM_CAMERA_HERE = 11006;

    private CaptureActivityHandler handler;
    private ViewfinderView viewfinderView;
    private ImageButton back;
    private ImageButton btnFlash;
    private TextView btnAlbum;
    private boolean isFlashOn = false;
    private boolean hasSurface;
    private Vector<BarcodeFormat> decodeFormats;
    private String characterSet;
    private InactivityTimer inactivityTimer;
    private MediaPlayer mediaPlayer;
    private boolean playBeep;
    private static final float BEEP_VOLUME = 0.10f;
    private boolean vibrate;
    private ProgressDialog mProgress;
    private Bitmap scanBitmap;
    private boolean cameraBlocked = false;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        // v3.6：全屏沉浸，内容延伸到状态栏/导航栏之下，视觉上摄像头才是真全屏
        try {
            Insets.applyWindow(this);
        } catch (Throwable ignored) {
        }
        setContentView(R.layout.activity_scanner);

        // 工具栏让出状态栏高度（避免刘海/状态栏图标压住返回键）
        padToolbarForStatusBar();

        viewfinderView = findViewById(R.id.viewfinder_content);
        back = findViewById(R.id.btn_back);
        if (back != null) {
            back.setOnClickListener(v -> finish());
        }

        btnFlash = findViewById(R.id.btn_flash);
        if (btnFlash != null) {
            btnFlash.setOnClickListener(flashListener);
        }

        btnAlbum = findViewById(R.id.btn_album);
        if (btnAlbum != null) {
            btnAlbum.setOnClickListener(albumOnClick);
        }

        hasSurface = false;
        try {
            inactivityTimer = new InactivityTimer(this);
        } catch (Throwable ignored) {
        }

        // 自身兜底校验相机权限：没有就申请，避免 CameraManager 初始化时崩
        if (ContextCompat.checkSelfPermission(this, android.Manifest.permission.CAMERA)
                != PackageManager.PERMISSION_GRANTED) {
            cameraBlocked = true;
            Toast.makeText(this, "需要相机权限才能扫码，正在申请…", Toast.LENGTH_SHORT).show();
            ActivityCompat.requestPermissions(this,
                    new String[]{android.Manifest.permission.CAMERA}, REQ_PERM_CAMERA_HERE);
        } else {
            initCameraManager();
        }
    }

    /** 工具栏顶栏高度 = 状态栏高度 + 56dp，兼容 Android 5~15。 */
    private void padToolbarForStatusBar() {
        try {
            View toolbar = findViewById(R.id.toolbar);
            if (toolbar == null) return;
            int sb = Insets.statusBarHeight(this);
            int base = (int) (56 * getResources().getDisplayMetrics().density + 0.5f);
            android.view.ViewGroup.LayoutParams lp = toolbar.getLayoutParams();
            lp.height = sb + base;
            toolbar.setLayoutParams(lp);
            toolbar.setPadding(toolbar.getPaddingLeft(), sb,
                    toolbar.getPaddingRight(), toolbar.getPaddingBottom());
        } catch (Throwable t) {
            Log.w(TAG, "工具栏安全区处理失败", t);
        }
    }

    /** 延迟到有权限后再初始化 CameraManager，避免无权限时抛异常。 */
    private void initCameraManager() {
        try {
            CameraManager.init(getApplication());
            cameraBlocked = false;
        } catch (Throwable t) {
            cameraBlocked = true;
            Log.e(TAG, "相机初始化失败", t);
            Toast.makeText(this, "相机初始化失败：" + t.getClass().getSimpleName()
                    + "\n可用「手动配置」代替扫码", Toast.LENGTH_LONG).show();
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions,
                                           @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == REQ_PERM_CAMERA_HERE) {
            if (grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED) {
                initCameraManager();
                // 权限刚给，重新走一遍 surface 流程
                try {
                    SurfaceView sv = findViewById(R.id.scanner_view);
                    if (sv != null) initCamera(sv.getHolder());
                } catch (Throwable ignored) {
                }
            } else {
                Toast.makeText(this, "未授予相机权限，无法扫码。\n请返回后使用「手动配置」", Toast.LENGTH_LONG).show();
                finish();
            }
        }
    }

    private final View.OnClickListener albumOnClick = new View.OnClickListener() {
        @Override
        public void onClick(View view) {
            try {
                Intent innerIntent = new Intent(Intent.ACTION_GET_CONTENT);
                innerIntent.setType("image/*");
                startActivityForResult(innerIntent, REQUEST_CODE_SCAN_GALLERY);
            } catch (Throwable t) {
                Toast.makeText(CaptureActivity.this, "无法打开相册", Toast.LENGTH_SHORT).show();
            }
        }
    };

    @Override
    protected void onActivityResult(final int requestCode, int resultCode, Intent data) {
        if (resultCode == RESULT_OK && requestCode == REQUEST_CODE_SCAN_GALLERY) {
            handleAlbumPic(data);
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    /** 处理选中的图片。 */
    private void handleAlbumPic(Intent data) {
        if (data == null || data.getData() == null) {
            return;
        }
        final Uri uri = data.getData();
        try {
            mProgress = new ProgressDialog(CaptureActivity.this);
            mProgress.setMessage("正在识别…");
            mProgress.setCancelable(false);
            mProgress.show();
        } catch (Throwable ignored) {
        }

        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                Result result = null;
                try {
                    result = scanningImage(uri);
                } catch (Throwable t) {
                    Log.e(TAG, "相册图片识别失败", t);
                }
                try {
                    if (mProgress != null && mProgress.isShowing()) mProgress.dismiss();
                } catch (Throwable ignored) {
                }

                if (result != null) {
                    Intent resultIntent = new Intent();
                    Bundle bundle = getIntent().getExtras();
                    if (bundle == null) bundle = new Bundle();
                    bundle.putString(AppConstants.INTENT_EXTRA_KEY_QR_SCAN, result.getText());
                    resultIntent.putExtras(bundle);
                    CaptureActivity.this.setResult(RESULT_OK, resultIntent);
                    finish();
                } else {
                    Toast.makeText(CaptureActivity.this, R.string.note_identify_failed, Toast.LENGTH_SHORT).show();
                }
            }
        });
    }

    /** 识别图片中的二维码。 */
    public Result scanningImage(Uri uri) {
        if (uri == null) return null;
        Hashtable<DecodeHintType, String> hints = new Hashtable<>();
        hints.put(DecodeHintType.CHARACTER_SET, "UTF8");

        scanBitmap = BitmapUtil.decodeUri(this, uri, 500, 500);
        if (scanBitmap == null) return null;
        RGBLuminanceSource source = new RGBLuminanceSource(scanBitmap);
        BinaryBitmap bitmap1 = new BinaryBitmap(new HybridBinarizer(source));
        QRCodeReader reader = new QRCodeReader();
        try {
            return reader.decode(bitmap1, hints);
        } catch (NotFoundException | ChecksumException | FormatException e) {
            Log.w(TAG, "decode miss: " + e.getClass().getSimpleName());
        }
        return null;
    }

    @Override
    protected void onResume() {
        super.onResume();
        try {
            SurfaceView surfaceView = findViewById(R.id.scanner_view);
            if (surfaceView == null) return;
            SurfaceHolder surfaceHolder = surfaceView.getHolder();
            if (hasSurface) {
                initCamera(surfaceHolder);
            } else {
                surfaceHolder.addCallback(this);
                surfaceHolder.setType(SurfaceHolder.SURFACE_TYPE_PUSH_BUFFERS);
            }
        } catch (Throwable t) {
            Log.e(TAG, "onResume 相机恢复失败", t);
        }

        decodeFormats = null;
        characterSet = null;

        playBeep = true;
        try {
            AudioManager audioService = (AudioManager) getSystemService(AUDIO_SERVICE);
            if (audioService != null && audioService.getRingerMode() != AudioManager.RINGER_MODE_NORMAL) {
                playBeep = false;
            }
        } catch (Throwable ignored) {
        }
        initBeepSound();
        vibrate = true;
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (handler != null) {
            handler.quitSynchronously();
            handler = null;
        }
        try {
            CameraManager.get().closeDriver();
        } catch (Throwable ignored) {
        }
    }

    @Override
    protected void onDestroy() {
        try {
            if (inactivityTimer != null) inactivityTimer.shutdown();
        } catch (Throwable ignored) {
        }
        try {
            if (mediaPlayer != null) {
                mediaPlayer.release();
                mediaPlayer = null;
            }
        } catch (Throwable ignored) {
        }
        super.onDestroy();
    }

    /** 扫码结果回调。 */
    public void handleDecode(Result result, Bitmap barcode) {
        try {
            if (inactivityTimer != null) inactivityTimer.onActivity();
        } catch (Throwable ignored) {
        }
        playBeepSoundAndVibrate();
        String resultString = result == null ? null : result.getText();
        if (resultString == null || resultString.trim().isEmpty()) {
            Toast.makeText(CaptureActivity.this, R.string.note_scan_failed, Toast.LENGTH_SHORT).show();
        } else {
            Intent resultIntent = new Intent();
            Bundle bundle = getIntent().getExtras();
            if (bundle == null) bundle = new Bundle();
            bundle.putString(Constant.INTENT_EXTRA_KEY_QR_SCAN, resultString);
            resultIntent.putExtras(bundle);
            this.setResult(RESULT_OK, resultIntent);
        }
        CaptureActivity.this.finish();
    }

    private void initCamera(SurfaceHolder surfaceHolder) {
        if (cameraBlocked) return;
        try {
            CameraManager.get().openDriver(surfaceHolder);
        } catch (IOException ioe) {
            Toast.makeText(this, "无法打开摄像头，可能被其他应用占用", Toast.LENGTH_SHORT).show();
            return;
        } catch (Throwable t) {
            Log.e(TAG, "openDriver 失败", t);
            Toast.makeText(this, "相机启动失败：" + t.getClass().getSimpleName(), Toast.LENGTH_SHORT).show();
            return;
        }
        if (handler == null) {
            try {
                handler = new CaptureActivityHandler(this, decodeFormats, characterSet);
            } catch (Throwable t) {
                Log.e(TAG, "扫码 handler 初始化失败", t);
            }
        }
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        if (!hasSurface) {
            hasSurface = true;
            initCamera(holder);
        }
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        hasSurface = false;
    }

    public ViewfinderView getViewfinderView() {
        return viewfinderView;
    }

    public Handler getHandler() {
        return handler;
    }

    public void drawViewfinder() {
        if (viewfinderView != null) viewfinderView.drawViewfinder();
    }

    private void initBeepSound() {
        if (playBeep && mediaPlayer == null) {
            setVolumeControlStream(AudioManager.STREAM_MUSIC);
            try {
                mediaPlayer = new MediaPlayer();
                mediaPlayer.setAudioStreamType(AudioManager.STREAM_MUSIC);
                mediaPlayer.setOnCompletionListener(beepListener);

                AssetFileDescriptor file = getResources().openRawResourceFd(R.raw.beep);
                if (file == null) {
                    mediaPlayer = null;
                    return;
                }
                mediaPlayer.setDataSource(file.getFileDescriptor(), file.getStartOffset(), file.getLength());
                file.close();
                mediaPlayer.setVolume(BEEP_VOLUME, BEEP_VOLUME);
                mediaPlayer.prepare();
            } catch (Throwable e) {
                if (mediaPlayer != null) {
                    try {
                        mediaPlayer.release();
                    } catch (Throwable ignored) {
                    }
                }
                mediaPlayer = null;
            }
        }
    }

    private static final long VIBRATE_DURATION = 200L;

    private void playBeepSoundAndVibrate() {
        try {
            if (playBeep && mediaPlayer != null) mediaPlayer.start();
        } catch (Throwable ignored) {
        }
        try {
            if (vibrate) {
                Vibrator vibrator = (Vibrator) getSystemService(VIBRATOR_SERVICE);
                if (vibrator != null && vibrator.hasVibrator()) {
                    vibrator.vibrate(VIBRATE_DURATION);
                }
            }
        } catch (Throwable ignored) {
        }
    }

    private final OnCompletionListener beepListener = new OnCompletionListener() {
        @Override
        public void onCompletion(MediaPlayer mediaPlayer) {
            mediaPlayer.seekTo(0);
        }
    };

    /** 闪光灯开关。 */
    private final View.OnClickListener flashListener = new View.OnClickListener() {
        @Override
        public void onClick(View view) {
            try {
                boolean isSuccess = CameraManager.get().setFlashLight(!isFlashOn);
                if (!isSuccess) {
                    Toast.makeText(CaptureActivity.this, R.string.note_no_flashlight, Toast.LENGTH_SHORT).show();
                    return;
                }
                if (isFlashOn) {
                    btnFlash.setImageResource(R.drawable.flash_off);
                    isFlashOn = false;
                } else {
                    btnFlash.setImageResource(R.drawable.flash_on);
                    isFlashOn = true;
                }
            } catch (Throwable e) {
                Toast.makeText(CaptureActivity.this, "闪光灯不可用", Toast.LENGTH_SHORT).show();
            }
        }
    };
}
