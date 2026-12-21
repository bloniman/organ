package me.minusorgans;

public enum Part {
    LEFT_ARM, RIGHT_ARM, LEFT_EYE, RIGHT_EYE, LEFT_EAR, RIGHT_EAR, LEFT_LEG, RIGHT_LEG,
    TOES, FINGERS, HEART, LEFT_LUNG, RIGHT_LUNG, LIVER, STOMACH, INTESTINES, BRAIN, SPINE, TEETH;

    public String nice() { return name().toLowerCase().replace('_', ' '); }
}
