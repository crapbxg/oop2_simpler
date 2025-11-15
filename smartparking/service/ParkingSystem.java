package service;

import main.*;
import exceptions.SlotUnavailableException;
import util.Constants;


/**
 * ParkingSystem (simplified):
 * - in-memory bookings & tickets
 * - uses AuthService.addCurrentUser / removeCurrentUser to write to record.txt
 * - nested non-static class BookingValidator is used to validate new bookings
 */
public class ParkingSystem {
    private ParkingLot lot;
    private AuthService auth;
    private BillingService billing;

    // in-memory storage
    private Booking[] bookings;
    private int bookingCount;
    private ParkingTicket[] activeTickets;
    private int ticketCount;

    // Overloaded constructors (requirement)
    public ParkingSystem(ParkingLot lot, AuthService auth, BillingService billing) {
        this.lot = lot;
        this.auth = auth;
        this.billing = billing;
        this.bookings = new Booking[1000];
        this.bookingCount = 0;
        this.activeTickets = new ParkingTicket[1000];
        this.ticketCount = 0;
    }

    public ParkingSystem(ParkingLot lot, AuthService auth) {
        this(lot, auth, new BillingService(Double.valueOf(20.0)));
    }

    /**
     * Book a slot automatically (no preferred spot).
     * Uses BookingValidator to prevent overlapping bookings for the same vehicle.
     */
    public Booking bookSlot(Customer c, Vehicle v) throws SlotUnavailableException {
        BookingValidator validator = new BookingValidator();

        long now = System.currentTimeMillis();
        long ends = now + 60L * 60L * 1000L; // default 1 hour

        if (!validator.canBook(c, v, now, ends)) {
            throw new SlotUnavailableException("Overlapping booking exists for vehicle: " + v.getLicensePlate());
        }

        ParkingSpot p = lot.findFreeSpotForVehicle(v.getVehicleType());
        if (p == null) throw new SlotUnavailableException("No free spots available");

        String id = c.getUsername() + "_" + now;
        Booking b = new Booking(id, c.getUsername(), v.getLicensePlate(), p.getSpotId(), now, ends);

        if (bookingCount < bookings.length) bookings[bookingCount++] = b;
        return b;
    }

    /**
     * Book a slot with preferred spot id.
     * Uses BookingValidator as well.
     */
    public Booking bookSlot(Customer c, Vehicle v, String preferredSpotId) throws SlotUnavailableException {
        BookingValidator validator = new BookingValidator();

        long now = System.currentTimeMillis();
        long ends = now + 60L * 60L * 1000L; // default 1 hour

        if (!validator.canBook(c, v, now, ends)) {
            throw new SlotUnavailableException("Overlapping booking exists for vehicle: " + v.getLicensePlate());
        }

        ParkingSpot pref = lot.findSpot(preferredSpotId);
        if (pref != null && pref.isFree() && pref.getSpotType().equals(v.getVehicleType())) {
            String id = c.getUsername() + "_" + now;
            Booking b = new Booking(id, c.getUsername(), v.getLicensePlate(), pref.getSpotId(), now, ends);
            if (bookingCount < bookings.length) bookings[bookingCount++] = b;
            return b;
        }

        // fallback to automatic allocation
        return bookSlot(c, v);
    }

    /**
     * Cancel a booking (by id and username).
     */
    public boolean cancelBooking(String bookingId, String username) {
        for (int i = 0; i < bookingCount; i++) {
            Booking b = bookings[i];
            if (b != null && b.getBookingId().equals(bookingId)
                    && b.getUsername().equals(username)
                    && b.getStatus().equals("ACTIVE")) {
                b.cancel();
                return true;
            }
        }
        return false;
    }

    /**
     * markEntry: allocate a parking spot and create ticket.
     * Also appends username to record.txt via AuthService (single file).
     */
    public ParkingTicket markEntry(String username, String vehicleLicense) {
        ParkingSpot chosen = null;

        // consume a matching active booking if present
        for (int i = 0; i < bookingCount; i++) {
            Booking b = bookings[i];
            if (b != null && b.getUsername().equals(username)
                    && b.getVehicleLicense().equals(vehicleLicense)
                    && b.getStatus().equals("ACTIVE")) {
                ParkingSpot p = lot.findSpot(b.getPreferredSpotId());
                if (p != null && (p.isFree() || p.getStatus().equals(Constants.SPOT_RESERVED))) {
                    chosen = p;
                    b.markExpired(); // consume the booking
                    break;
                }
            }
        }

        // otherwise pick any free spot
        if (chosen == null) {
            chosen = lot.findFreeSpotForVehicle(Constants.VEHICLE_CAR);
            if (chosen == null) chosen = lot.findFreeSpotForVehicle(Constants.VEHICLE_MOTORCYCLE);
        }

        if (chosen == null) return null;

        boolean ok = chosen.occupy(vehicleLicense);
        if (!ok) return null;

        long now = System.currentTimeMillis();
        String ticketId = username + "_T_" + now;
        ParkingTicket t = new ParkingTicket(ticketId, chosen.getSpotId(), now);
        if (ticketCount < activeTickets.length) activeTickets[ticketCount++] = t;

        // record username in the single persistent file
        auth.addCurrentUser(username);

        return t;
    }

    /**
     * markExit: close ticket, calculate fee, attempt payment, vacate spot,
     * and remove the username from the single persistent file via AuthService.
     */
    public Double markExit(String ticketId) throws Exception {
        for (int i = 0; i < ticketCount; i++) {
            ParkingTicket t = activeTickets[i];
            if (t != null && t.getTicketId().equals(ticketId) && t.isOpen()) {
                long now = System.currentTimeMillis();
                Double amount = billing.calculateFee(t.getEntryTimeMillis(), now);
                t.closeTicket(now, amount);

                String username = extractUsernameFromTicketId(ticketId);
                User u = auth.findUserByUsername(username);
                if (u instanceof Customer) {
                    Customer c = (Customer) u;
                    boolean paid = c.getAccount().processPayment(username, amount.doubleValue());
                    if (!paid) throw new Exception("Payment failed: insufficient funds");
                }

                ParkingSpot p = lot.findSpot(t.getSpotId());
                if (p != null) p.vacate();

                // update single persistent file
                auth.removeCurrentUser(username);

                return amount;
            }
        }
        return null;
    }

    private String extractUsernameFromTicketId(String ticketId) {
        String[] parts = ticketId.split("_T_");
        if (parts.length >= 1) return parts[0];
        return ticketId;
    }

    /**
     * Returns a human-readable live status of all floors and spots.
     */
    public String getLiveStatus() {
        StringBuilder sb = new StringBuilder();
        Floor[] floors = lot.getFloors();
        for (int i = 0; i < floors.length; i++) {
            sb.append("Floor ").append(floors[i].getFloorNumber()).append("\n");
            ParkingSpot[] spots = floors[i].getSpots();
            for (int j = 0; j < spots.length; j++) {
                ParkingSpot p = spots[j];
                if (p == null) continue;
                sb.append(p.getSpotId()).append(": ").append(p.getStatus())
                        .append(" ").append(p.getCurrentVehicleLicense()).append("\n");
            }
        }
        return sb.toString();
    }

    public Booking[] getActiveBookings() {
        return bookings;
    }

    public ParkingTicket[] getActiveTickets() {
        return activeTickets;
    }

    /**
     * Nested non-static class (requirement): BookingValidator
     * This validator checks whether a new booking would overlap an existing ACTIVE booking
     * for the same vehicle.
     */
    private class BookingValidator {
        public boolean canBook(Customer c, Vehicle v, long startMillis, long endMillis) {
            // check overlap with existing bookings
            for (int i = 0; i < bookingCount; i++) {
                Booking b = bookings[i];
                if (b == null) continue;
                if (b.getVehicleLicense().equals(v.getLicensePlate()) && b.getStatus().equals("ACTIVE")) {
                    // Check for time overlap
                    if (!(endMillis < b.getStartTimeMillis() || startMillis > b.getEndTimeMillis())) {
                        return false;
                    }
                }
            }
            return true;
        }
    }
}
