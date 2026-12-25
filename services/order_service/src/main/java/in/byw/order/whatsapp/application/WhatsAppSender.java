package in.byw.order.whatsapp.application;

public interface WhatsAppSender {
    enum Outcome { ACCEPTED, SAFE_RETRY, REJECTED, UNKNOWN }

    record Result(Outcome outcome, String messageId) {
        public Result {
            if (outcome == Outcome.ACCEPTED && (messageId == null || messageId.isBlank() || messageId.length() > 255)) {
                throw new IllegalArgumentException("Invalid provider acknowledgement");
            }
            if (outcome != Outcome.ACCEPTED) messageId = null;
        }

        @Override public String toString() { return "Result[" + outcome + "]"; }
    }

    Result send(String phone, long totalPaidInPaise, java.util.UUID jobId);
}
