package edu.group17.roommates.gmail;

import edu.group17.roommates.email.EmailMessage;
import jakarta.mail.Message.RecipientType;
import jakarta.mail.MessagingException;
import jakarta.mail.Session;
import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;
import jakarta.mail.internet.MimeMessage;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.Base64;
import java.util.Properties;

import static java.nio.charset.StandardCharsets.UTF_8;

final class GmailMimeEncoder {
    private static final int MIME_LINE_LIMIT = 998;

    private GmailMimeEncoder() {}

    static String encode(EmailMessage message) {
        try {
            InternetAddress sender = mailbox(message.senderAddress());
            InternetAddress recipient = mailbox(message.recipientAddress());
            var properties = new Properties();
            properties.setProperty("mail.from", sender.getAddress());
            var mime = new MimeMessage(Session.getInstance(properties));
            mime.setFrom(sender);
            mime.setRecipient(RecipientType.TO, recipient);
            mime.setSubject(message.subject(), UTF_8.name());
            mime.setText(canonicalText(message.body()), UTF_8.name(), "plain");
            mime.setHeader("Content-Transfer-Encoding", "base64");

            var bytes = new ByteArrayOutputStream();
            mime.writeTo(bytes);
            byte[] raw = bytes.toByteArray();
            verifyLineLengths(raw);
            return Base64.getUrlEncoder().withoutPadding().encodeToString(raw);
        } catch (MessagingException | IOException exception) {
            throw invalidMessage();
        }
    }

    private static InternetAddress mailbox(String value) throws AddressException {
        if (value.chars().anyMatch(character -> character < ' ' || character > '~')) throw new AddressException();
        var addresses = InternetAddress.parse(value, true);
        if (addresses.length != 1 || addresses[0].isGroup() || !value.equals(addresses[0].getAddress())) {
            throw new AddressException();
        }
        addresses[0].validate();
        return addresses[0];
    }

    private static String canonicalText(String body) {
        return body.replace("\r\n", "\n").replace('\r', '\n').replace("\n", "\r\n");
    }

    private static void verifyLineLengths(byte[] message) {
        int lineLength = 0;
        for (byte character : message) {
            if (character == '\n') lineLength = 0;
            else if (character != '\r' && ++lineLength > MIME_LINE_LIMIT) throw invalidMessage();
        }
    }

    private static IllegalArgumentException invalidMessage() {
        return new IllegalArgumentException("Invalid email address or message format");
    }
}
