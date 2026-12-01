package cc.huoyan.receipt.sdk.client;

/**
 * 两域独立状态；支持某能力不等于已激活或模型就绪。
 */
public final class SdkSnapshot {
    public final Domain object;
    public final Domain face;

    public SdkSnapshot(Domain object, Domain face) {
        this.object = object;
        this.face = face;
    }

    public static final class Domain {
        public final boolean recognize, learn, detectFace;
        public final String version, state, error;
        public final Boolean modelReady, certificateValid;
        /**
         * 私钥丢失时，即使残留证书与模型为真也不能开放入口。
         */
        public final Boolean keyLost;

        public Domain(boolean recognize, boolean learn, boolean detectFace, String version,
                      String state, Boolean modelReady, Boolean certificateValid, String error) {
            this(recognize, learn, detectFace, version, state, modelReady, certificateValid, null, error);
        }

        public Domain(boolean recognize, boolean learn, boolean detectFace, String version,
                      String state, Boolean modelReady, Boolean certificateValid, Boolean keyLost, String error) {
            this.recognize = recognize;
            this.learn = learn;
            this.detectFace = detectFace;
            this.version = version;
            this.state = state;
            this.modelReady = modelReady;
            this.certificateValid = certificateValid;
            this.keyLost = keyLost;
            this.error = error;
        }
    }
}
