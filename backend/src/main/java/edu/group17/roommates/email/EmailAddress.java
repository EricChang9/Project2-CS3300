package edu.group17.roommates.email;

import jakarta.mail.internet.AddressException;
import jakarta.mail.internet.InternetAddress;

/** Shared validation for a single bare mailbox address. */
public final class EmailAddress {
    private EmailAddress() {}

    public static boolean isValidMailbox(String value) {
        try {
            parseMailbox(value);
            return true;
        } catch (AddressException failure) {
            return false;
        }
    }

    public static InternetAddress parseMailbox(String value) throws AddressException {
        if (value == null || value.length() > 254 || value.chars().anyMatch(character -> character < ' ' || character > '~')) {
            throw new AddressException();
        }
        var addresses = InternetAddress.parse(value, true);
        if (addresses.length != 1 || addresses[0].isGroup() || !value.equals(addresses[0].getAddress())) {
            throw new AddressException();
        }
        addresses[0].validate();
        return addresses[0];
    }
}
