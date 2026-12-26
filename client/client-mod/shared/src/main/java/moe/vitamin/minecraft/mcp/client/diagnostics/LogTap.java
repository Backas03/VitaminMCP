package moe.vitamin.minecraft.mcp.client.diagnostics;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.core.LogEvent;
import org.apache.logging.log4j.core.LoggerContext;
import org.apache.logging.log4j.core.appender.AbstractAppender;
import org.apache.logging.log4j.core.config.Property;
import org.apache.logging.log4j.message.Message;

public final class LogTap extends AbstractAppender {

    static final String NAME = "VitaminMCP-client";

    private static final String OWN_LOGGER = "vitaminmcp-client";

    private final Diagnosis diagnosis;

    private LogTap(Diagnosis diagnosis) {
        super(NAME, null, null, true, Property.EMPTY_ARRAY);
        this.diagnosis = diagnosis;
    }

    public static void open(Diagnosis diagnosis) {
        LogTap tap = new LogTap(diagnosis);
        tap.start();
        ((LoggerContext) LogManager.getContext(false)).getConfiguration().getRootLogger().addAppender(tap, null, null);
    }

    @Override
    @SuppressWarnings("deprecation")
    public void append(LogEvent event) {
        if (!OWN_LOGGER.equals(event.getLoggerName())) {
            Message message = event.getMessage();
            diagnosis.logged(event.getTimeMillis(), event.getLevel().name(), event.getLoggerName(),
                    message.getFormat(), message.getParameters(), message::getFormattedMessage, event.getThrown());
        }
    }
}
