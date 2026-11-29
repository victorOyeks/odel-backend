package com.odel.results.client;

/** No push: each batch is a CSV file the ICT unit loads into the portal (the spec's fallback when there is no API). */
public class FilePortal implements PortalGateway {
    @Override
    public String mode() {
        return "csv";
    }

    @Override
    public Outcome send(PortalRecord r) {
        return new Outcome("PENDING", null, "Download the batch's portal file and give it to the ICT unit.");
    }
}
