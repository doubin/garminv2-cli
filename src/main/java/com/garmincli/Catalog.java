package com.garmincli;

import java.util.ArrayList;
import java.util.List;

/** Every Garmin Connect Developer Program endpoint this tool knows about. */
final class Catalog {
    private Catalog() {}

    enum Range { NONE, UPLOAD, BACKFILL }

    /**
     * @param pathParams  names substituted into {braces} in the path (required)
     * @param queryParams extra optional query parameters
     * @param verified    false = path is from memory of Garmin's docs; check against your developer-portal spec
     */
    record Endpoint(String name, String group, String method, String path, Range range,
                    List<String> pathParams, List<String> queryParams, boolean body, boolean verified, String desc) {
        /** Personal API (API-key) endpoints vs the partner OAuth endpoints. */
        boolean personal() { return group.startsWith("Personal"); }
    }

    private static final String W = "/wellness-api/rest";
    private static final String T = "/training-api";

    static final List<Endpoint> ALL = build();

    static Endpoint find(String key) {
        try {
            int i = Integer.parseInt(key);
            if (i >= 1 && i <= ALL.size()) return ALL.get(i - 1);
        } catch (NumberFormatException ignored) {}
        for (Endpoint e : ALL) if (e.name.equalsIgnoreCase(key)) return e;
        return null;
    }

    private static List<Endpoint> build() {
        List<Endpoint> l = new ArrayList<>();

        // ---------------- User API
        l.add(ep("user-id", "User", "GET", W + "/user/id", Range.NONE, "Garmin API user id for this token"));
        l.add(ep("user-permissions", "User", "GET", W + "/user/permissions", Range.NONE, "Data permissions the user granted"));
        l.add(ep("user-deregister", "User", "DELETE", W + "/user/registration", Range.NONE, "Deregister user (deletes the access token!)"));

        // ---------------- Health API summaries (pull by upload time, max 24h window)
        String[][] health = {
            {"dailies", "Daily summaries: steps, calories, distance, heart rate"},
            {"epochs", "15-minute activity epochs"},
            {"sleeps", "Sleep summaries and stages"},
            {"bodyComps", "Body composition (weight, BMI, fat, muscle)"},
            {"stressDetails", "Stress and body battery detail"},
            {"userMetrics", "VO2 max, fitness age"},
            {"pulseOx", "Pulse oximetry (SpO2)"},
            {"allDayRespiration", "All-day respiration rate"},
            {"healthSnapshot", "Health snapshot sessions"},
            {"hrv", "Heart rate variability"},
            {"bloodPressures", "Blood pressure readings"},
            {"skinTemp", "Skin temperature"},
        };
        for (String[] h : health) l.add(ep(h[0], "Health", "GET", W + "/" + h[0], Range.UPLOAD, h[1]));

        // ---------------- Activity API
        l.add(ep("activities", "Activity", "GET", W + "/activities", Range.UPLOAD, "Activity summaries"));
        l.add(ep("activityDetails", "Activity", "GET", W + "/activityDetails", Range.UPLOAD, "Activity summaries with per-sample detail"));
        l.add(ep("manuallyUpdatedActivities", "Activity", "GET", W + "/manuallyUpdatedActivities", Range.UPLOAD, "Activities edited manually by the user"));
        l.add(ep("moveIQActivities", "Activity", "GET", W + "/moveiq", Range.UPLOAD, "Auto-detected MoveIQ activities"));
        l.add(new Endpoint("activityFile", "Activity", "GET", W + "/activityFile", Range.NONE,
                List.of(), List.of("id", "token"), false, true, "Download an original activity file (FIT/TCX/GPX) by callback id/token"));

        // ---------------- Backfill (async: Garmin responds 202 and pushes data to your webhook; max 90 days per request)
        String[] backfill = {"dailies", "epochs", "sleeps", "bodyComps", "stressDetails", "userMetrics", "pulseOx",
                "allDayRespiration", "healthSnapshot", "hrv", "bloodPressures", "skinTemp", "activities", "activityDetails"};
        for (String b : backfill)
            l.add(ep("backfill-" + b, "Backfill", "GET", W + "/backfill/" + b, Range.BACKFILL, "Request historical " + b + " (delivered to your webhook)"));

        // ---------------- Training API (workouts + schedules)
        l.add(new Endpoint("workouts-list", "Training", "GET", T + "/workout", Range.NONE, List.of(), List.of("start", "limit"), false, false, "List workouts"));
        l.add(new Endpoint("workout-get", "Training", "GET", T + "/workout/{id}", Range.NONE, List.of("id"), List.of(), false, false, "Get one workout"));
        l.add(new Endpoint("workout-create", "Training", "POST", T + "/workout", Range.NONE, List.of(), List.of(), true, false, "Create a workout (JSON body)"));
        l.add(new Endpoint("workout-update", "Training", "PUT", T + "/workout/{id}", Range.NONE, List.of("id"), List.of(), true, false, "Update a workout (JSON body)"));
        l.add(new Endpoint("workout-delete", "Training", "DELETE", T + "/workout/{id}", Range.NONE, List.of("id"), List.of(), false, false, "Delete a workout"));
        l.add(new Endpoint("schedules-list", "Training", "GET", T + "/schedule", Range.NONE, List.of(), List.of("startDate", "endDate"), false, false, "List workout schedules (yyyy-MM-dd)"));
        l.add(new Endpoint("schedule-get", "Training", "GET", T + "/schedule/{id}", Range.NONE, List.of("id"), List.of(), false, false, "Get one schedule"));
        l.add(new Endpoint("schedule-create", "Training", "POST", T + "/schedule", Range.NONE, List.of(), List.of(), true, false, "Schedule a workout (JSON body)"));
        l.add(new Endpoint("schedule-update", "Training", "PUT", T + "/schedule/{id}", Range.NONE, List.of("id"), List.of(), true, false, "Update a schedule (JSON body)"));
        l.add(new Endpoint("schedule-delete", "Training", "DELETE", T + "/schedule/{id}", Range.NONE, List.of("id"), List.of(), false, false, "Delete a schedule"));

        // ---------------- Courses API
        l.add(new Endpoint("course-get", "Courses", "GET", T + "/courses/v1/course/{id}", Range.NONE, List.of("id"), List.of(), false, false, "Get a course"));
        l.add(new Endpoint("course-create", "Courses", "POST", T + "/courses/v1/course", Range.NONE, List.of(), List.of(), true, false, "Create a course (JSON body)"));

        // ---------------- Women's Health API
        add(l, ep("menstrual-cycle", "Women's Health", "GET", W + "/mct", Range.UPLOAD, "Menstrual cycle tracking summaries"), false);
        add(l, ep("pregnancy", "Women's Health", "GET", W + "/pregnancy", Range.UPLOAD, "Pregnancy tracking summaries"), false);
        personal(l);
        return l;
    }

    /**
     * Personal API endpoints (source: garmin/connect-personal-api-python). Query params prefixed with "!" are required.
     * Date path/query params accept from= / to= / date= in any format TimeUtil understands.
     */
    private static void personal(List<Endpoint> l) {
        String[] d = {"start_date", "end_date"};
        p(l, "Wellness", "stress-daily", "/usersummary-service/stats/stress/daily/{start_date}/{end_date}", d, "Daily stress stats");
        p(l, "Wellness", "steps-daily", "/usersummary-service/stats/steps/daily/{start_date}/{end_date}", d, "Daily steps stats");
        p(l, "Wellness", "hydration-daily", "/usersummary-service/stats/hydration/daily/{start_date}/{end_date}", d, "Daily hydration stats");
        p(l, "Wellness", "weight-goal", "/goal-service/goal/user/effective/weightgoal/{start_date}/{end_date}", d, "Effective weight goal");
        p(l, "Wellness", "weight-range", "/weight-service/weight/range/{start_date}/{end_date}?includeAll=true", d, "Weight entries in range");
        p(l, "Wellness", "food-logs", "/nutrition-service/food/logs/{calendar_date}", new String[]{"calendar_date"}, "Nutrition log for a day");
        p(l, "Wellness", "sleep-daily", "/sleep-service/sleep/dailySleep", new String[]{}, "!date", "Sleep for a day");
        p(l, "Wellness", "sleep-summaries", "/sleep-service/sleep/dailySleepSummariesByDate", new String[]{}, "!startDate,!endDate", "Sleep summaries in range");
        p(l, "Wellness", "body-battery", "/wellness-service/wellness/bodyBattery/reports/daily", new String[]{}, "!startDate,!endDate,chunks", "Body Battery report");
        p(l, "Wellness", "daily-summaries", "/usersummary-service/v2/dailysummaries", new String[]{}, "!startDate,!endDate", "Daily summaries (v2)");
        p(l, "Wellness", "heart-rate-daily", "/wellness-service/wellness/dailyHeartRate", new String[]{}, "!date", "Heart rate for a day");
        p(l, "Wellness", "hrv-day", "/hrv-service/hrv/{calendar_date}", new String[]{"calendar_date"}, "HRV for a day");
        p(l, "Wellness", "hrv-range", "/hrv-service/hrv/daily/{start_date}/{end_date}", d, "HRV over a range");
        p(l, "Wellness", "vo2max-range", "/metrics-service/metrics/maxmet/daily/{start_date}/{end_date}", d, "", "VO2 max over a range (optional sport=)", "sport");
        p(l, "Wellness", "hr-zones", "/biometric-service/heartRateZones/v2", new String[]{}, "Heart rate zones");
        p(l, "Wellness", "fitness-age", "/fitnessage-service/fitnessage/v2/{calendar_date}", new String[]{"calendar_date"}, "Fitness age");
        p(l, "Wellness", "spo2-acclimation", "/wellness-service/wellness/daily/spo2acclimation/{calendar_date}", new String[]{"calendar_date"}, "SpO2 acclimation");
        p(l, "Wellness", "menstrual-summary", "/periodichealth-service/menstrualcycle/summary/{calendar_date}", new String[]{"calendar_date"}, "Menstrual cycle summary");
        p(l, "Wellness", "menstrual-dayview", "/periodichealth-service/menstrualcycle/dayview/{calendar_date}", new String[]{"calendar_date"}, "", "Menstrual cycle day view (optional todayDate=)", "todayDate");
        p(l, "Wellness", "user-settings", "/userprofile-service/userprofile/settings", new String[]{}, "User profile settings");
        p(l, "Activities", "activity-range-summary", "/wellnessactivity-service/activity/summary/range/{start_date}/{end_date}", d, "Activity summary over a range");
        p(l, "Activities", "activity-search", "/activitylist-service/activities/search/activities", new String[]{}, "start,limit,startDate,endDate,activityType,activitySubType", "Search activities (start default 0, limit default 20)");
        p(l, "Activities", "activity-types", "/activity-service/activity/activityTypes/simple", new String[]{}, "Activity types");
        p(l, "Activities", "activity-get", "/activity-service/activity/{activity_id}", new String[]{"activity_id"}, "One activity");
        p(l, "Activities", "activity-workouts", "/activity-service/activity/{activity_id}/workouts", new String[]{"activity_id"}, "Workouts linked to an activity");
        p(l, "Activities", "activity-download", "/download-service/files/activity/{activity_id}", new String[]{"activity_id"}, "Download activity files (ZIP) - use out=file.zip");
    }

    private static void p(List<Endpoint> l, String sub, String name, String path, String[] pathParams, String desc) {
        p(l, sub, name, path, pathParams, "", desc);
    }

    private static void p(List<Endpoint> l, String sub, String name, String path, String[] pathParams, String queryCsv, String desc) {
        List<String> q = queryCsv.isEmpty() ? List.of() : List.of(queryCsv.split(","));
        l.add(new Endpoint(name, "Personal " + sub, "GET", path, Range.NONE, List.of(pathParams), q, false, true, desc));
    }

    private static void p(List<Endpoint> l, String sub, String name, String path, String[] pathParams, String queryCsv, String desc, String extraQuery) {
        p(l, sub, name, path, pathParams, extraQuery, desc);
    }

    private static Endpoint ep(String name, String group, String method, String path, Range r, String desc) {
        return new Endpoint(name, group, method, path, r, List.of(), List.of(), false, true, desc);
    }

    private static void add(List<Endpoint> l, Endpoint e, boolean verified) {
        l.add(new Endpoint(e.name, e.group, e.method, e.path, e.range, e.pathParams, e.queryParams, e.body, verified, e.desc));
    }
}
