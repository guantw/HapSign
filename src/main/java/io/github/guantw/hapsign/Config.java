package io.github.guantw.hapsign;

import java.util.Set;

final class Config {
    static final String VERSION = "0.1.0";
    static final String BASE_URL = "https://devecostudio.huawei.com";
    static final String CLOUD_BASE_URL = "https://connect-api.cloud.huawei.com";
    static final String LOGIN_AUTH_PATH = "console/DevEcoIDE/apply";
    static final String LOGIN_SUCCESS_PATH = "console/DevEcoIDE/loginSuccess";
    static final String TEMP_TOKEN_CHECK_PATH = "authrouter/auth/api/temptoken/check";
    static final String JWT_TOKEN_CHECK_PATH = "authrouter/auth/api/jwToken/check";
    static final String API_USER_TEAM = "/api/ups/user-permission-service/v1/user-team-list";
    static final String API_CERT_LIST = "/api/cps/harmony-cert-manage/v1/cert/list";
    static final String API_CERT_ADD = "/api/cps/harmony-cert-manage/v1/cert/add";
    static final String API_CERT_DELETE = "/api/cps/harmony-cert-manage/v1/cert/delete";
    static final String API_DEVICE_LIST = "/api/cps/device-manage/v1/device/list";
    static final String API_DEVICE_ADD = "/api/cps/device-manage/v1/device/add";
    static final String API_PROVISION_LIST = "/api/cps/provision-manage/v1/provision/list";
    static final String API_TEST_PROVISION_ADD = "/api/cps/provision-manage/v1/ide/test/provision/add";
    static final String API_REAL_PROVISION_ADD = "/api/cps/provision-manage/v1/provision/add";
    static final String API_PROVISION_DELETE = "/api/cps/provision-manage/v1/provision/delete";
    static final String API_APP_BRIEF_INFO = "/api/amis/app-manage/v1/manage/app/brief-info/list";
    static final String API_AGGREGATE_INFO = "/api/cpms/project-service/v1/services-aggregate-info";
    static final String API_REAPPLY_URL = "/api/amis/app-manage/v1/objects/url/reapply";
    static final String API_AGREEMENT = "/authrouter/unrealname/agreement";
    static final String APP_ID = "1007";
    static final String LOGIN_PROTOCOL_VERSION = "5.0.5";
    static final String KEY_ALG = "EC";
    static final String KEY_SIZE = "256";
    static final int KEY_VALIDITY_DAYS = 9125;
    static final String KEY_ALIAS = "debugKey";
    static final String KEY_DNAME = "CN=DebugKey,OU=,O=,L=,ST=,C=";
    static final String SIGN_ALG = "SHA256withECDSA";
    static final String HAP_SIGN_ALG = "SHA256withECDSA";
    static final String HAP_COMPATIBLE_VERSION = "10";
    static final String DEVICE_TYPE_PHONE = "4";
    static final String DEVICE_TYPE_WEARABLE = "2";
    static final String DEVICE_TYPE_TV = "8";
    static final String DEVICE_TYPE_ROUTER = "9";
    static final String DEVICE_TYPE_LITE_WEARABLE = "1";
    static final int ERR_NOT_HARMONY_USER = 205389904;
    static final int ERR_CERT_EXCEED_LIMIT = 205389872;
    static final int ERR_DEVICE_EXCEED_LIMIT = 205389859;
    static final int ERR_DEVICE_DUPLICATE = 205389857;
    static final int ERR_DEVICE_UDID_DUPLICATE = 205389858;
    static final int ERR_PROVISION_EXCEED_LIMIT = 205389938;
    static final int ERR_PROVISION_EXCEED_LIMIT_2 = 205389845;
    static final int ERR_APP_ID_INVALID = 205389959;
    static final int ERR_TOKEN_INVALID_CODE = 4000;
    static final String HEADER_OAUTH2_TOKEN = "oauth2Token";
    static final String HEADER_UID = "uid";
    static final String HEADER_TEAM_ID = "teamId";
    static final String HEADER_ACCESS_TOKEN = "accessToken";
    static final String HEADER_JWT_TOKEN = "jwtToken";
    static final String HEADER_REFRESH = "refresh";
    static final String HEADER_USER_AGENT = "User-Agent";
    static final String HEADER_ACCEPT_LANGUAGE = "Accept-Language";
    static final String USER_AGENT = "Chrome/49.0.2623.75";
    static final String ACCEPT_LANGUAGE = "zh-CN";
    static final Set<String> ACL_PERMISSIONS = Set.of(
            "ohos.permission.ACCESS_DDK_HID",
            "ohos.permission.ACCESS_DDK_USB",
            "ohos.permission.ALLOW_EXTERNAL_NATIVE_CODE",
            "ohos.permission.CUSTOM_SANDBOX",
            "ohos.permission.FILE_ACCESS_PERSIST",
            "ohos.permission.INPUT_MONITORING",
            "ohos.permission.INTERCEPT_INPUT_EVENT",
            "ohos.permission.READ_AUDIO",
            "ohos.permission.READ_CONTACTS",
            "ohos.permission.READ_IMAGEVIDEO",
            "ohos.permission.READ_PASTEBOARD",
            "ohos.permission.READ_WRITE_DESKTOP_DIRECTORY",
            "ohos.permission.READ_WRITE_DOCUMENTS_DIRECTORY",
            "ohos.permission.READ_WRITE_DOWNLOAD_DIRECTORY",
            "ohos.permission.READ_WRITE_USB_DEV",
            "ohos.permission.READ_WRITE_USER_FILE",
            "ohos.permission.SHORT_TERM_WRITE_IMAGEVIDEO",
            "ohos.permission.SYSTEM_FLOAT_WINDOW",
            "ohos.permission.WRITE_AUDIO",
            "ohos.permission.WRITE_CONTACTS",
            "ohos.permission.WRITE_IMAGEVIDEO",
            "ohos.permission.kernel.ALLOW_WRITABLE_CODE_MEMORY");
    private Config() {}
}
