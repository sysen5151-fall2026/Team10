package com.drivescope.config;
import com.drivescope.domain.*;
import com.drivescope.repository.*;
import lombok.RequiredArgsConstructor;
import org.springframework.boot.CommandLineRunner;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Component;
import org.springframework.core.annotation.Order;
@Component @Order(1) @RequiredArgsConstructor
public class DataInitializer implements CommandLineRunner {
    private final com.drivescope.security.InstallationGate installation;
 private final UserRepository users;private final VehicleRepository vehicles;private final VehicleModelRepository vehicleModels;private final OrganizationRepository organizations;private final PasswordEncoder encoder;
 public void run(String... args) {
    if (installation.closing()) return;

  Organization org=users.findByUsername("enterprise").map(AppUser::getEnterprise).filter(java.util.Objects::nonNull).orElseGet(()->organizations.findAll().stream().filter(o->o.getName().equals("Demo Automotive Group")).findFirst().orElseGet(()->{Organization o=new Organization();o.setName("Demo Automotive Group");return organizations.save(o);}));
  organizations.findAll().stream().filter(o->o.getAnalysisModelKey()==null||o.getAnalysisModelKey().isBlank()).forEach(o->{o.setAnalysisModelKey("yolo-llm");organizations.save(o);});
  create("admin","Administrator",UserRole.ADMIN,null);
  AppUser driver=create("driver","Driver",UserRole.DRIVER,null);
  create("enterprise","Enterprise Admin",UserRole.ENTERPRISE_ADMIN,org);
  create("researcher","Algorithm Researcher",UserRole.RESEARCHER,org);
  create("reviewer","Data Reviewer",UserRole.REVIEWER,org);
  for(AppUser u:users.findAll()) if(u.getOrganization()!=null && u.getRole()!=UserRole.ADMIN && u.getEnterprise()==null) {
   Organization enterprise=organizations.findAll().stream().filter(o->o.getName().equals(u.getOrganization())).findFirst().orElseGet(()->{Organization o=new Organization();o.setName(u.getOrganization());return organizations.save(o);});u.setEnterprise(enterprise);users.save(u);
  }
  VehicleModel model3=model(org,"TESLA-MODEL3-2024","Tesla","Model 3",2024,"Sedan","Battery Electric",5,"yolo-llm");
  VehicleModel rav4=model(org,"TOYOTA-RAV4-2024","Toyota","RAV4",2024,"SUV","Hybrid",5,"yolov8n");
  VehicleModel seal=model(org,"BYD-SEAL-2024","BYD","Seal",2024,"Sedan","Battery Electric",5,"yolo-llm");
  if(vehicles.findByVehicleCode("DS-A1001").isEmpty()) {Vehicle v=new Vehicle();v.setVehicleCode("DS-A1001");v.setManufacturerOrganization(org.getName());v.setModelName("Model 3");v.setBrand("Tesla");v.setModelYear(2024);v.setVehicleModel(model3);v.setOwner(driver);vehicles.save(v);}
  else {Vehicle v=vehicles.findByVehicleCode("DS-A1001").orElseThrow();v.setManufacturerOrganization(org.getName());if(v.getVehicleModel()==null||!v.getVehicleModel().getOrganization().equals(org.getName())){v.setVehicleModel(model3);v.setBrand("Tesla");v.setModelName("Model 3");v.setModelYear(2024);}vehicles.save(v);}
  demoVehicle(org,model3,"DEMO-M3-001","SIMM3A00000000001","driver_m3_01","Model 3 Driver 01");
  demoVehicle(org,model3,"DEMO-M3-002","SIMM3A00000000002","driver_m3_02","Model 3 Driver 02");
  demoVehicle(org,rav4,"DEMO-R4-001","SIMR4A00000000001","driver_r4_01","RAV4 Driver 01");
  demoVehicle(org,rav4,"DEMO-R4-002","SIMR4A00000000002","driver_r4_02","RAV4 Driver 02");
  demoVehicle(org,seal,"DEMO-SEAL-001","SIMBYS00000000001","driver_seal_01","Seal Driver 01");
  demoVehicle(org,seal,"DEMO-SEAL-002","SIMBYS00000000002","driver_seal_02","Seal Driver 02");
 }
 private VehicleModel model(Organization org,String code,String brand,String name,int year,String body,String powertrain,int seats,String analysis){return vehicleModels.findByOrganizationAndModelCode(org.getName(),code).orElseGet(()->{VehicleModel m=new VehicleModel();m.setOrganization(org.getName());m.setModelCode(code);m.setBrand(brand);m.setModelName(name);m.setModelYear(year);m.setBodyStyle(body);m.setPowertrain(powertrain);m.setSeats(seats);m.setAnalysisModelKey(analysis);m.setNotes("Simulated catalog entry using a publicly known vehicle model; not manufacturer-supplied data.");return vehicleModels.save(m);});}
 private void demoVehicle(Organization org,VehicleModel model,String code,String vin,String username,String driverName){AppUser owner=create(username,driverName,UserRole.DRIVER,org);owner.setOrganization(org.getName());owner.setEnterprise(org);users.save(owner);Vehicle v=vehicles.findByVehicleCode(code).orElseGet(Vehicle::new);v.setVehicleCode(code);v.setManufacturerOrganization(org.getName());v.setVehicleModel(model);v.setBrand(model.getBrand());v.setModelName(model.getModelName());v.setModelYear(model.getModelYear());v.setVin(vin);v.setLicensePlate("SIM-"+code.substring(code.length()-3));v.setOwner(owner);v.setOperationalStatus("ACTIVE");v.setNotes("Synthetic demonstration vehicle. VIN, plate and user are fictional.");vehicles.save(v);}
 private AppUser create(String username,String name,UserRole role,Organization org) {
  return users.findByUsername(username).orElseGet(()->{AppUser u=new AppUser();u.setUsername(username);u.setPasswordHash(encoder.encode("12345"));u.setDisplayName(name);u.setRole(role);if(org!=null){u.setOrganization(org.getName());u.setEnterprise(org);}return users.save(u);});
 }
}
