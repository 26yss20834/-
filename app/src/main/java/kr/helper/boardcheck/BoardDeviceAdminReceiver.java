package kr.helper.boardcheck;

import android.app.admin.DeviceAdminReceiver;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.widget.Toast;

public class BoardDeviceAdminReceiver extends DeviceAdminReceiver {

    public static ComponentName getComponentName(Context context) {
        return new ComponentName(context.getApplicationContext(), BoardDeviceAdminReceiver.class);
    }

    @Override
    public void onEnabled(Context context, Intent intent) {
        Toast.makeText(context, "기기 관리자 권한을 켰어요.", Toast.LENGTH_SHORT).show();
    }

    @Override
    public CharSequence onDisableRequested(Context context, Intent intent) {
        return "기기 관리자 권한을 끄면 화면 잠금 같은 선택적 관리 기능을 쓸 수 없어요.";
    }

    @Override
    public void onDisabled(Context context, Intent intent) {
        Toast.makeText(context, "기기 관리자 권한을 껐어요.", Toast.LENGTH_SHORT).show();
    }
}
