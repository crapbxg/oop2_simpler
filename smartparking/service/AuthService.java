package service;

import main.*;
import util.Constants;

import java.io.*;

/**
 * Simplified AuthService: tracks registered users (users_all.txt)
 * and maintains users_current.txt which is a simple list of usernames currently inside.
 */
public class AuthService {
    private String usersAllFilePath;
    private String usersCurrentFilePath;
    private User[] registeredUsers;
    private int registeredCount;

    public AuthService(String usersAllFilePath, String usersCurrentFilePath) {
        this.usersAllFilePath = usersAllFilePath;
        this.usersCurrentFilePath = usersCurrentFilePath;
        this.registeredUsers = new User[500];
        this.registeredCount = 0;
        loadUsersFromFile();
    }

    public String getUsersAllFilePath() {
        return usersAllFilePath;
    }

    public String getUsersCurrentFilePath() {
        return usersCurrentFilePath;
    }

    public void loadUsersFromFile() {
        File f = new File(usersAllFilePath);
        if (!f.exists()) return;
        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.trim().isEmpty()) continue;
                String[] parts = line.split("\\|", -1);
                if (parts.length < 5) continue;
                String username = parts[0];
                String hash = parts[1];
                String name = parts[2];
                String email = parts[3];
                String role = parts[4];
                User u = null;
                if (role.equals(Constants.ROLE_CUSTOMER)) {
                    u = new Customer(username, hash, name, email);
                } else if (role.equals(Constants.ROLE_ADMIN)) {
                    u = new Admin(username, hash, name, email);
                } else if (role.equals(Constants.ROLE_ATTENDANT)) {
                    u = new Attendant(username, hash, name, email);
                }
                if (u != null && registeredCount < registeredUsers.length) {
                    registeredUsers[registeredCount++] = u;
                }
            }
        } catch (IOException e) {
            System.out.println("Error loading users: " + e.getMessage());
        }
    }

    public void saveUserToFile(User u) {
        try (BufferedWriter bw = new BufferedWriter(new FileWriter(usersAllFilePath, true))) {
            String line = String.join("|", new String[]{u.getUsername(), u.getHashedPassword(), u.getName(), u.getEmail(), u.getRole()});
            bw.write(line);
            bw.newLine();
        } catch (IOException e) {
            System.out.println("Error saving user: " + e.getMessage());
        }
    }

    public void registerUser(User u) {
        if (registeredCount >= registeredUsers.length) return;
        registeredUsers[registeredCount++] = u;
        saveUserToFile(u);
    }

    public User login(String username, String password) {
        User u = findUserByUsername(username);
        if (u == null) return null;
        if (!u.checkPassword(password)) return null;
        // do not store sessions - entry is recorded only on actual parking entry
        return u;
    }

    public void addCurrentUser(String username) {
        File f = new File(usersCurrentFilePath);
        try (BufferedWriter bw = new BufferedWriter(new FileWriter(f, true))) {
            bw.write(username);
            bw.newLine();
        } catch (IOException e) {
            System.out.println("Error adding current user: " + e.getMessage());
        }
    }

    public void removeCurrentUser(String username) {
        File input = new File(usersCurrentFilePath);
        File temp = new File(usersCurrentFilePath + ".tmp");
        if (!input.exists()) return;

        try (BufferedReader br = new BufferedReader(new FileReader(input));
             BufferedWriter bw = new BufferedWriter(new FileWriter(temp))) {
            String line;
            while ((line = br.readLine()) != null) {
                if (line.trim().equals(username)) continue;
                bw.write(line);
                bw.newLine();
            }
        } catch (IOException e) {
            System.out.println("Error removing current user: " + e.getMessage());
        }

        if (temp.exists()) {
            input.delete();
            temp.renameTo(input);
        }
    }

    public String[] readCurrentUsers() {
        File f = new File(usersCurrentFilePath);
        if (!f.exists()) return new String[0];
        try (BufferedReader br = new BufferedReader(new FileReader(f))) {
            String line;
            StringBuilder sb = new StringBuilder();
            int count = 0;
            while ((line = br.readLine()) != null) {
                if (line.trim().isEmpty()) continue;
                sb.append(line).append("\n");
                count++;
            }
            if (count == 0) return new String[0];
            return sb.toString().split("\n");
        } catch (IOException e) {
            System.out.println("Error reading current users: " + e.getMessage());
            return new String[0];
        }
    }

    public User findUserByUsername(String username) {
        for (int i = 0; i < registeredCount; i++) {
            if (registeredUsers[i] != null && registeredUsers[i].getUsername().equals(username)) {
                return registeredUsers[i];
            }
        }
        return null;
    }
}